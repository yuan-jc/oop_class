package ripple.server.tcp.replication;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.ScheduledFuture;
import ripple.common.entity.Constants;
import ripple.common.tcp.message.SyncRequest;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.channels.ClosedChannelException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class BatchReplicationSender extends ReplicationSender {
    static final int MAX_WAIT_MILLIS = DefaultBatchPolicy.DEFAULT_MAX_WAIT_MILLIS;
    private final Set<String> endpoints;
    private final BatchPolicy policy;
    private final List<Attempt> queue = new ArrayList<>();
    private int queuedBytes = SyncBatchCodec.HEADER_BODY;
    private ScheduledFuture<?> flushTimer;

    BatchReplicationSender(Set<String> endpoints) {
        this(endpoints, new DefaultBatchPolicy());
    }

    BatchReplicationSender(Set<String> endpoints, BatchPolicy policy) {
        this.endpoints = Objects.requireNonNull(endpoints, "endpoints");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override protected void sendAttempt(ChannelHandlerContext ctx, Attempt attempt) {
        ChannelPromise promise = attempt.promise;
        int bytes = allowsBatch(ctx.channel()) && !(attempt.request instanceof ripple.server.tcp.delivery.DeliveryRequest)
                ? entryUpperBound(attempt.request) : Integer.MAX_VALUE;
        if (bytes > policy.maxEntryBytes()) {
            flushBatch(ctx);
            ctx.writeAndFlush(attempt.request, promise);
            return;
        }
        if (queuedBytes + bytes > policy.maxBodyBytes() || (!queue.isEmpty()
                && queue.get(0).request.getFromId() != attempt.request.getFromId())) flushBatch(ctx);
        queue.add(attempt);
        queuedBytes += bytes;
        if (queue.size() == 1) {
            flushTimer = ctx.executor().schedule(() -> flushBatch(ctx), policy.maxWaitMillis(), TimeUnit.MILLISECONDS);
        }
        if (queue.size() >= policy.maxCount()) flushBatch(ctx);
    }

    private boolean allowsBatch(Channel channel) {
        if (endpoints.isEmpty() || !(channel.remoteAddress() instanceof InetSocketAddress)) return false;
        InetSocketAddress remote = (InetSocketAddress) channel.remoteAddress();
        String host = remote.getHostString();
        return endpoints.contains((host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + remote.getPort());
    }

    /** Exact legacy body size for small entries, also an upper bound on compact bodies. */
    private int entryUpperBound(SyncRequest request) {
        int maxEntry = policy.maxEntryBytes();
        int size = 2 * 40 + 12 + fieldBytes(request.getOperationType(), maxEntry)
                + fieldBytes(request.getApplicationName(), maxEntry) + fieldBytes(request.getKey(), maxEntry);
        if (Constants.MESSAGE_TYPE_UPDATE.equals(request.getOperationType())) {
            size += fieldBytes(request.getValue(), maxEntry);
        } else if (Constants.MESSAGE_TYPE_INCREMENTAL_UPDATE.equals(request.getOperationType())) {
            size += 40 + fieldBytes(request.getAtomicOperation(), maxEntry) + fieldBytes(request.getValue(), maxEntry);
        } else if (!Constants.MESSAGE_TYPE_DELETE.equals(request.getOperationType())) {
            return Integer.MAX_VALUE;
        }
        return size;
    }

    private static int fieldBytes(String value, int maxEntry) {
        if (value == null || value.length() > maxEntry) return maxEntry + 1;
        return 4 + value.getBytes(StandardCharsets.UTF_8).length;
    }

    private void flushBatch(ChannelHandlerContext ctx) {
        if (flushTimer != null) flushTimer.cancel(false);
        flushTimer = null;
        if (queue.isEmpty()) return;
        List<Attempt> sent = new ArrayList<>(queue);
        queue.clear();
        queuedBytes = SyncBatchCodec.HEADER_BODY;
        if (sent.size() == 1) {
            Attempt only = sent.get(0);
            ctx.writeAndFlush(only.request, only.promise);
            return;
        }
        List<SyncRequest> entries = new ArrayList<>(sent.size());
        for (Attempt attempt : sent) entries.add(attempt.request);
        ctx.writeAndFlush(new SyncBatch(entries)).addListener(result -> {
            for (Attempt attempt : sent) {
                if (result.isSuccess()) attempt.promise.trySuccess();
                else attempt.promise.tryFailure(result.cause());
            }
        });
    }

    @Override public void close(ChannelHandlerContext ctx, ChannelPromise promise) {
        // Best effort on a local close; never infer delivery from the socket write.
        if (ctx.channel().isActive()) flushBatch(ctx);
        ctx.close(promise);
    }

    @Override public void channelInactive(ChannelHandlerContext ctx) {
        if (flushTimer != null) flushTimer.cancel(false);
        flushTimer = null;
        for (Attempt attempt : queue) attempt.promise.tryFailure(new ClosedChannelException());
        queue.clear();
        queuedBytes = SyncBatchCodec.HEADER_BODY;
        super.channelInactive(ctx);
    }
}
