package ripple.server.tcp.delivery;

import io.netty.channel.Channel;
import ripple.common.delivery.DeliveryPump;
import ripple.common.delivery.RetryPolicy;
import ripple.common.delivery.SqliteJournal;
import ripple.common.entity.*;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import ripple.server.core.Node;
import ripple.server.helper.Api;
import ripple.server.tcp.replication.ReplicationSender;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Direct fan-out. The source owns peer tickets; every node owns its local subscriptions. */
public final class DurableReplication {
    private final Node node;
    private final SqliteJournal journal;
    private final DeliveryPump pump;
    private final Map<ClientMetadata, Channel> connecting = new ConcurrentHashMap<>();

    public DurableReplication(Node node, SqliteJournal journal) {
        this.node = node;
        this.journal = journal;
        this.pump = new DeliveryPump(journal, this::send, RetryPolicy.exponential());
        journal.restore((app, key, peer) -> {
            node.getSubscription().computeIfAbsent(new Item(app, key), k -> new HashSet<>()).add(peer);
            node.getConnectedClients().add(peer);
        });
    }

    public void validateConfiguration() {
        if (!"unordered".equals(DeliveryProtocolFactory.configuredDefault().mode()))
            throw new IllegalArgumentException("Durable replication currently requires unordered delivery");
        for (NodeMetadata peer : node.getNodeList()) {
            if (!"unordered".equals(DeliveryProtocolFactory.configured(peer.getId()).mode()))
                throw new IllegalArgumentException("Durable replication currently requires unordered delivery");
        }
    }

    public void start() {
        pump.start();
    }

    public void stop() {
        pump.close();
        connecting.clear();
    }

    public void subscription(String app, String key, ClientMetadata target, boolean add) {
        journal.subscription(app, key, target, add);
    }

    public Result accept(AbstractMessage message, boolean local) {
        Set<ClientMetadata> targets = new HashSet<>();
        if (local) {
            for (NodeMetadata peer : node.getNodeList())
                if (peer.getId() != node.getId()) targets.add(new ClientMetadata(peer.getAddress(), peer.getPort()));
        }
        Item item = new Item(message.getApplicationName(), message.getKey());
        targets.addAll(node.getSubscription().getOrDefault(item, Collections.emptySet()));
        return journal.accept(message, targets);
    }

    private void send(SqliteJournal.Task task) {
        ClientMetadata peer = task.target;
        Channel channel = node.getApiServer().findChannel(peer.getAddress(), peer.getPort());
        if (channel == null) {
            Channel pending = connecting.get(peer);
            if (pending != null && pending.isOpen()) {
                if (!pending.isActive()) return;
                channel = pending;
            } else {
                channel = node.getApiServer().connect(peer.getAddress(), peer.getPort());
                if (channel == null) return;
                connecting.put(peer, channel);
                final Channel opened = channel;
                channel.closeFuture().addListener(f -> connecting.remove(peer, opened));
                if (!channel.isActive()) return;
            }
        }
        write(task, channel);
    }

    private void write(SqliteJournal.Task task, Channel channel) {
        if (!channel.isActive() || !channel.isWritable()) return;
        AbstractMessage message = journal.read(task.messageId);
        if (message == null) throw new IllegalStateException("Missing pending message " + task.messageId);
        SyncRequest request = Api.syncRequest(message, node.getId());
        ReplicationSender.send(channel, request, () -> pump.confirmed(task.ticket));
    }
}
