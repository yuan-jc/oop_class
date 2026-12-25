package ripple.server.tcp.delivery;

import io.netty.channel.Channel;
import ripple.common.tcp.message.SyncRequest;
import ripple.server.tcp.replication.ReplicationSender;
import java.util.*;
import java.util.function.Supplier;

/** Per-peer queue, capacity, ACK and retry infrastructure survives connection replacement. */
public abstract class DeliverySender {
    public static final int LIMIT = 4096;
    protected final DeliveryProtocolFactory protocol;
    protected final UUID session = UUID.randomUUID();
    private final DeliveryConfirmation confirmation;
    private final Map<String, Lane> lanes = new LinkedHashMap<>();
    private final Map<UUID, Entry> pending = new LinkedHashMap<>();
    private final java.util.concurrent.Executor executor;

    protected DeliverySender(DeliveryProtocolFactory protocol, DeliveryConfirmation confirmation, java.util.concurrent.Executor executor) {
        this.protocol = Objects.requireNonNull(protocol);
        this.confirmation = Objects.requireNonNull(confirmation);
        this.executor = executor;
    }
    protected abstract String laneKey(SyncRequest request);
    protected abstract SyncRequest prepare(SyncRequest request, Lane lane, boolean direct);
    protected abstract boolean maySend(Entry entry);
    public abstract boolean requiresDirectDelivery();
    public abstract void retryTracked(UUID message, Runnable resubmit, Runnable missingSequence);
    public final synchronized boolean hasCapacity() { return pending.size() < LIMIT && lanes.size() < LIMIT; }
    public final synchronized void submit(SyncRequest request, Supplier<Channel> channel, Runnable confirmed) {
        submit(request, channel, confirmed, false);
    }
    public final synchronized void submit(SyncRequest request, Supplier<Channel> channel, Runnable confirmed, boolean direct) {
        if (pending.containsKey(request.getMessageUuid())) { pump(); return; }
        if (pending.size() >= LIMIT) throw new IllegalStateException("Delivery pending limit reached");
        String key = laneKey(request);
        Lane lane = lanes.get(key);
        if (lane == null) {
            if (lanes.size() >= LIMIT) throw new IllegalStateException("Delivery lane limit reached");
            lanes.put(key, lane = new Lane());
        }
        SyncRequest outbound = prepare(request, lane, direct);
        Entry entry = new Entry(outbound, channel, confirmed, lane);
        pending.put(request.getMessageUuid(), entry);
        lane.entries.add(entry);
        pump();
    }
    public final synchronized void pump() {
        long now = System.nanoTime();
        for (Entry entry : new ArrayList<>(pending.values())) {
            if (!maySend(entry)) continue;
            if (entry.lastAttempt != 0 && now - entry.lastAttempt < 5_000_000_000L) continue;
            Channel channel = entry.channel.get();
            if (channel == null || !channel.isActive()) continue;
            entry.lastAttempt = now;
            ReplicationSender.send(channel, entry.request, confirmation, () -> executor.execute(() -> acknowledge(entry)));
        }
    }
    /** Tracker ticks explicitly retry heads, including after a failed response or replacement connection. */
    public final synchronized void retry() {
        for (Entry entry : pending.values()) entry.lastAttempt = 0;
        pump();
    }
    private synchronized void acknowledge(Entry entry) {
        if (!pending.containsKey(entry.request.getMessageUuid())) return;
        // Persist Tracker progress first. If it throws, keep the head for a safe duplicate retry.
        entry.confirmed.run();
        pending.remove(entry.request.getMessageUuid());
        entry.lane.entries.remove(entry);
        pump();
    }
    public final synchronized int pendingCount() { return pending.size(); }
    public final synchronized boolean contains(UUID message) { return pending.containsKey(message); }
    protected static final class Lane {
        long sequence;
        final Deque<Entry> entries = new ArrayDeque<>();
    }
    protected static final class Entry {
        final SyncRequest request;
        final Supplier<Channel> channel;
        final Runnable confirmed;
        final Lane lane;
        long lastAttempt;
        Entry(SyncRequest request, Supplier<Channel> channel, Runnable confirmed, Lane lane) {
            this.request = request; this.channel = channel; this.confirmed = confirmed; this.lane = lane;
        }
    }
}
