package ripple.server.tcp.delivery;

import io.netty.channel.Channel;
import ripple.common.entity.AbstractMessage;
import ripple.common.entity.NodeMetadata;
import ripple.common.tcp.*;
import ripple.common.tcp.message.*;
import ripple.server.core.Node;
import ripple.server.helper.Api;
import ripple.server.tcp.handler.SyncRequestHandler;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;

/** Node lifetime state, deliberately independent of Netty channel lifetime. */
public final class DeliveryManager {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(DeliveryManager.class);
    private final Node node;
    private final Map<Integer, DeliverySender> senders = new HashMap<>();
    private final DeliveryProtocols protocols;
    private final Map<Integer, DeliveryReceiver> receivers = new HashMap<>();
    private final DeliveryReceiver unordered;
    private final Semaphore receiving = new Semaphore(DeliverySender.LIMIT);
    public DeliveryManager(Node node) {
        this(node, DeliveryProtocols.defaults());
    }
    public DeliveryManager(Node node, DeliveryProtocols protocols) {
        this.node = node;
        this.protocols = protocols;
        for (DeliveryProtocolFactory factory : protocols.factories()) receivers.put(factory.wireId(), factory.createReceiver());
        unordered = receivers.get(protocols.named("unordered").wireId());
        protocols.configuredDefault(); // fail fast on invalid global configuration
    }
    private synchronized DeliverySender sender(int peer) {
        return senders.computeIfAbsent(peer, id -> protocols.configured(id).createSender(node.getExecutorService()));
    }
    public synchronized boolean hasCapacity() {
        for (NodeMetadata peer : node.getNodeList()) if (peer.getId() != node.getId() && !sender(peer.getId()).hasCapacity()) return false;
        return true;
    }
    public void submit(AbstractMessage message, int peer) {
        SyncRequest request = Api.syncRequest(message, node.getId());
        sender(peer).submit(request, () -> {
            NodeMetadata metadata = node.findServerById(peer);
            return metadata == null || node.getApiServer() == null ? null
                    : node.getApiServer().findChannel(metadata.getAddress(), metadata.getPort());
        }, () -> node.getTracker().recordAck(message.getUuid(), message.getLastUpdateServerId(), peer), direct(message));
    }
    /** Mixed mode sources use direct fanout so another overlay edge cannot bypass a failed head. */
    public boolean direct(AbstractMessage message) {
        if (message.getLastUpdateServerId() != node.getId()) return false;
        for (NodeMetadata peer : node.getNodeList()) {
            if (peer.getId() != node.getId() && sender(peer.getId()).requiresDirectDelivery()) return true;
        }
        return false;
    }
    /** Reserve source commit order even for peers which are currently offline. */
    public void submitOrderedTargets(AbstractMessage message) {
        if (!direct(message) || node.getOverlay() == null) return;
        for (NodeMetadata peer : node.getOverlay().calculateNodesToCollectAck(message)) {
            if (peer.getId() != node.getId()) submit(message, peer.getId());
        }
    }
    public void trackerRetry(AbstractMessage message, int peer) {
        DeliverySender sender = sender(peer);
        // Ordered sequence state is never reconstructed from Tracker's unordered persisted ACK enumeration.
        sender.retryTracked(message.getUuid(), () -> submit(message, peer), () -> {
            LOGGER.error("Cannot restore ordered delivery {} to peer {} without its in-memory sequence; reconcile old Tracker state before restarting delivery",
                    message.getUuid(), peer);
        });
    }
    public synchronized void retry() { for (DeliverySender sender : senders.values()) sender.retry(); }
    public Result receiveUnordered(SyncRequest request, java.util.function.Supplier<Result> apply) {
        return unordered.receive(request, apply);
    }
    public Result receive(DeliveryRequest request, java.util.function.Supplier<Result> apply) {
        protocols.byId(request.protocolId);
        return receivers.get(request.protocolId).receive(request, apply);
    }
    public void install(MessageHandler handler) {
        handler.registerHandler(MessageType.DELIVERY_REQUEST, (ctx, message) -> {
            DeliveryRequest request = (DeliveryRequest) message;
            if (!receiving.tryAcquire()) { respond(ctx, request, Result.STORAGE_FAILURE); return null; }
            try {
                node.getExecutorService().execute(() -> {
                    try {
                        Result result = receive(request,
                                () -> ((SyncResponse) new SyncRequestHandler(node).handle(ctx, request)).getResult());
                        respond(ctx, request, result);
                    } catch (RuntimeException failure) { respond(ctx, request, Result.STORAGE_FAILURE); }
                    finally { receiving.release(); }
                });
            } catch (RejectedExecutionException stopped) {
                receiving.release(); respond(ctx, request, Result.STORAGE_FAILURE);
            }
            return null;
        });
    }
    private static void respond(io.netty.channel.ChannelHandlerContext ctx, SyncRequest request, Result result) {
        SyncResponse response = new SyncResponse(); response.setUuid(request.getUuid()); response.setResult(result);
        ctx.writeAndFlush(response);
    }
}
