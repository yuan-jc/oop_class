package ripple.server.tcp.replication;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.After;
import org.junit.Test;
import ripple.common.entity.AbstractMessage;
import ripple.common.entity.DeleteMessage;
import ripple.common.entity.IncrementalUpdateMessage;
import ripple.common.entity.NodeMetadata;
import ripple.common.entity.UpdateMessage;
import ripple.common.storage.MessagePersistence;
import ripple.common.tcp.MessageCodecRegistry;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.Handler;
import ripple.common.tcp.WireProtocolFactory;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import ripple.common.tcp.message.SyncResponse;
import ripple.server.core.Node;
import ripple.server.tcp.NettyServer;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ReplicationProtocolTest {
    private static final String PEER = "127.0.0.1:12345";
    private final List<EmbeddedChannel> channels = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final String packed = System.getProperty("ripple.wire.packedFrame");
    private final String compact = System.getProperty("ripple.wire.compact");
    private final String compression = System.getProperty("ripple.wire.frameCompression");

    @After public void cleanup() {
        for (EmbeddedChannel channel : channels) channel.finishAndReleaseAll();
        for (Node node : nodes) {
            node.getExecutorService().shutdownNow();
            node.getStorage().close();
        }
        restore("ripple.wire.packedFrame", packed);
        restore("ripple.wire.compact", compact);
        restore("ripple.wire.frameCompression", compression);
    }

    @Test public void factorySelectionAndCapabilityGate() {
        assertTrue(ReplicationFactory.select(null, null, "single", PEER).createSender() instanceof SingleReplicationSender);
        assertTrue(ReplicationFactory.select(null, "batch", "single", PEER).createSender() instanceof BatchReplicationSender);
        assertTrue(ReplicationFactory.select("single", "batch", "batch", PEER).createSender() instanceof SingleReplicationSender);
        assertTrue(ReplicationFactory.select(null, null, "batch", PEER).createReceiver(null) instanceof BatchReplicationReceiver);
        assertFalse(ReplicationFactory.select(null, null, "single", PEER).createReceiver(null) instanceof BatchReplicationReceiver);
        assertThrows(IllegalArgumentException.class, () -> ReplicationFactory.select(null, "", "single", PEER));
        assertThrows(IllegalArgumentException.class, () -> ReplicationFactory.select("typo", "batch", "single", PEER));
        assertThrows(IllegalArgumentException.class, () -> ReplicationFactory.select("batch", null, "single", "host:65536"));

        // The unlisted connection sends immediately and can be decoded by a legacy-only pipeline.
        wire(false);
        EmbeddedChannel oldPeer = channel(null, null, 12346, false);
        EmbeddedChannel unlisted = channel(factory("batch", PEER), null, 12346, true);
        EmbeddedChannel noAllowList = channel(factory("batch", ""), null, 12345, true);
        EmbeddedChannel defaults = channel(factory("single", PEER), null, 12345, true);
        for (EmbeddedChannel sender : Arrays.asList(unlisted, noAllowList, defaults)) {
            SyncRequest request = request(1);
            ReplicationSender.send(sender, request, () -> fail("write isn't confirmation"));
            transfer(sender, oldPeer);
            assertEquals(request.getUuid(), ((SyncRequest) oldPeer.readInbound()).getUuid());
            assertNull(oldPeer.readInbound());
        }
    }

    @Test public void packingSavesMeasuredApplicationFrameBytesForIdenticalUpdates() {
        for (boolean packed : new boolean[]{false, true}) {
            wire(packed);
            EmbeddedChannel single = channel(factory("single", PEER), null, 12345, true);
            EmbeddedChannel batch = channel(factory("batch", PEER), null, 12345, true);
            for (int i = 0; i < 32; i++) {
                SyncRequest request = request(i);
                ReplicationSender.send(single, request, () -> {});
                ReplicationSender.send(batch, request, () -> {});
            }
            assertTrue(batch.outboundMessages().isEmpty());
            batch.advanceTimeBy(9, TimeUnit.MILLISECONDS);
            batch.runScheduledPendingTasks();
            assertTrue(batch.outboundMessages().isEmpty());
            batch.advanceTimeBy(1, TimeUnit.MILLISECONDS);
            batch.runScheduledPendingTasks();
            int[] baseline = exchange(single, false);
            int[] optimized = exchange(batch, true);
            System.out.printf("REPLICATION %s: 32 updates, request single=%d batch=%d, response single=%d batch=%d, "
                            + "total single=%d batch=%d bytes, scheduled flush=10 ms%n", packed ? "Packed+compact" : "v0",
                    baseline[0], optimized[0], baseline[1], optimized[1], baseline[0] + baseline[1], optimized[0] + optimized[1]);
            assertTrue(optimized[0] > 0 && optimized[0] < baseline[0]);
            assertTrue(optimized[1] > 0);
            assertEquals(baseline[1], optimized[1]);
        }
    }

    @Test public void orderedPersistenceAndIndependentConfirmationAndRetry() {
        for (boolean packed : new boolean[]{false, true}) {
            wire(packed);
            ReplicationFactory factory = factory("batch", PEER);
            List<AbstractMessage> applied = new ArrayList<>();
            AtomicInteger failures = new AtomicInteger();
            Node storage = new Node(2, null, ":memory:", "127.0.0.1") {
                @Override public void updateCpuLoad(long delay) { }
                @Override public Result propagateMessage(AbstractMessage message) {
                    applied.add(message);
                    if (message instanceof IncrementalUpdateMessage && failures.getAndIncrement() == 0) {
                        throw new IllegalStateException("injected per-entry write failure");
                    }
                    return MessagePersistence.store(getStorage(), message);
                }
            };
            nodes.add(storage);
            EmbeddedChannel sender = channel(factory, null, 12345, true);
            EmbeddedChannel receiver = channel(factory, storage, 34567, false);
            SyncRequest first = request(1);
            SyncRequest failed = request(2);
            failed.setOperationType("incremental_update");
            failed.setBaseMessageUuid(first.getMessageUuid());
            failed.setAtomicOperation("append");
            SyncRequest last = request(3);
            last.setOperationType("delete");
            List<UUID> confirmed = new ArrayList<>();
            for (SyncRequest request : Arrays.asList(first, failed, last)) {
                ReplicationSender.send(sender, request, () -> confirmed.add(request.getMessageUuid()));
            }
            assertTrue(confirmed.isEmpty());
            tick(sender);
            transfer(sender, receiver);
            assertTrue(applied.get(0) instanceof UpdateMessage);
            IncrementalUpdateMessage delta = (IncrementalUpdateMessage) applied.get(1);
            assertEquals(first.getMessageUuid(), delta.getBaseMessageUuid());
            assertEquals("append", delta.getAtomicOperation());
            assertEquals(failed.getValue(), delta.getValue());
            assertTrue(applied.get(2) instanceof DeleteMessage);
            for (int i = 0; i < 3; i++) {
                SyncRequest original = Arrays.asList(first, failed, last).get(i);
                assertEquals(original.getMessageUuid(), applied.get(i).getUuid());
                assertEquals(original.getFromId(), applied.get(i).getFromId());
                assertEquals(original.getLastUpdate(), applied.get(i).getLastUpdate());
                assertEquals(original.getLastUpdateServerId(), applied.get(i).getLastUpdateServerId());
            }
            transfer(receiver, sender);
            assertEquals(Arrays.asList(first.getMessageUuid(), last.getMessageUuid()), confirmed);
            assertFalse(storage.getStorage().getMessageService().exist(failed.getMessageUuid()));

            // A retry uses a fresh correlation UUID but the same persistent identity. A duplicate is also confirmed.
            failed.setUuid(UUID.randomUUID());
            last.setUuid(UUID.randomUUID());
            for (SyncRequest request : Arrays.asList(failed, last)) {
                ReplicationSender.send(sender, request, () -> confirmed.add(request.getMessageUuid()));
            }
            tick(sender);
            transfer(sender, receiver);
            transfer(receiver, sender);
            assertEquals(Arrays.asList(first.getMessageUuid(), last.getMessageUuid(), failed.getMessageUuid(), last.getMessageUuid()), confirmed);
            assertTrue(storage.getStorage().getMessageService().exist(failed.getMessageUuid()));
        }
    }

    @Test public void thresholdsCloseAndLostResponseLeaveRequestsUnconfirmed() {
        wire(true);
        ReplicationFactory factory = factory("batch", PEER);
        EmbeddedChannel sender = channel(factory, null, 12345, true);
        EmbeddedChannel decoder = channel(factory, null, 23456, false);
        AtomicInteger acks = new AtomicInteger();
        for (int i = 0; i < SyncBatchCodec.MAX_COUNT; i++) {
            ReplicationSender.send(sender, request(i), acks::incrementAndGet);
        }
        transfer(sender, decoder);
        assertEquals(SyncBatchCodec.MAX_COUNT, ((SyncBatch) decoder.readInbound()).entries.size());
        assertNull(decoder.readInbound());

        for (int i = 0; i < 45; i++) {
            SyncRequest request = request(i);
            char[] value = new char[330];
            Arrays.fill(value, 'x');
            request.setValue(new String(value));
            ReplicationSender.send(sender, request, acks::incrementAndGet);
        }
        assertFalse(sender.outboundMessages().isEmpty()); // byte cap fired before the count or timer
        sender.close(); // best-effort flush of the remainder
        int entries = 0;
        ByteBuf frame;
        while ((frame = sender.readOutbound()) != null) {
            assertTrue(frame.readableBytes() <= SyncBatchCodec.MAX_BODY + 4);
            decoder.writeInbound(frame);
            entries += ((SyncBatch) decoder.readInbound()).entries.size();
        }
        assertEquals(45, entries);
        assertEquals(0, acks.get());

        EmbeddedChannel lost = channel(factory, null, 12345, true);
        SyncRequest request = request(100);
        ReplicationSender.send(lost, request, acks::incrementAndGet);
        tick(lost);
        assertTrue(drainBytes(lost) > 0);
        lost.advanceTimeBy(6, TimeUnit.SECONDS);
        lost.runScheduledPendingTasks();
        // An ACK from an expired attempt (or wrong connection) cannot confirm another attempt.
        SyncResponse late = new SyncResponse();
        late.setUuid(request.getUuid());
        late.setResult(Result.SUCCESS);
        decoder.writeOutbound(late);
        transfer(decoder, lost);
        assertEquals(0, acks.get());
    }

    @Test public void trackerRetryWaitsForPerRequestSuccess() {
        wire(false);
        Node source = new Node(1, null, ":memory:", "127.0.0.1") {
            @Override public void updateCpuLoad(long delay) { }
        };
        nodes.add(source);
        ReplicationFactory factory = factory("batch", PEER);
        EmbeddedChannel sender = channel(factory, null, 12345, true);
        EmbeddedChannel peer = channel(factory, null, 34567, false);
        source.getNodeList().add(new NodeMetadata(2, "127.0.0.1", 12345));
        source.setApiServer(new NettyServer(source, "127.0.0.1", 12344) {
            @Override public Channel findChannel(String address, int port) { return sender; }
        });
        UpdateMessage first = new UpdateMessage("app", "key", "first", new Date(123), 1);
        UpdateMessage second = new UpdateMessage("app", "key", "second", new Date(124), 1);
        for (UpdateMessage message : Arrays.asList(first, second)) {
            assertEquals(Result.SUCCESS, MessagePersistence.store(source.getStorage(), message));
            assertTrue(source.getStorage().getAckService().initAck(message.getUuid(), Collections.singletonList(2)));
        }
        source.getTracker().retry();
        assertTrue(sender.outboundMessages().isEmpty());
        tick(sender);
        transfer(sender, peer);
        SyncBatch attempts = peer.readInbound();
        for (SyncRequest entry : attempts.entries) {
            assertEquals(Collections.singleton(2), source.getTracker().getNodesToRetry(entry.getMessageUuid()));
            SyncResponse response = new SyncResponse();
            response.setUuid(entry.getUuid());
            response.setResult(entry.getMessageUuid().equals(first.getUuid()) ? Result.SUCCESS : Result.STORAGE_FAILURE);
            peer.writeOutbound(response);
        }
        transfer(peer, sender);
        long ackDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!source.getTracker().getNodesToRetry(first.getUuid()).isEmpty() && System.nanoTime() < ackDeadline) Thread.yield();
        assertTrue(source.getTracker().getNodesToRetry(first.getUuid()).isEmpty());
        assertEquals(Collections.singleton(2), source.getTracker().getNodesToRetry(second.getUuid()));
        source.getTracker().retry();
        tick(sender);
        transfer(sender, peer);
        SyncRequest retried = peer.readInbound();
        assertEquals(second.getUuid(), retried.getMessageUuid());
        assertEquals(1, retried.getFromId());
        assertNull(peer.readInbound());
    }

    @Test public void actualElapsedTimeToFlushSmallBurst() {
        wire(true);
        EmbeddedChannel sender = channel(factory("batch", PEER), null, 12345, true);
        SyncRequest first = request(1);
        SyncRequest second = request(2);
        sender.unfreezeTime();
        long start = System.nanoTime();
        ReplicationSender.send(sender, first, () -> {});
        ReplicationSender.send(sender, second, () -> {});
        while (sender.outboundMessages().isEmpty() && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2)) {
            sender.runScheduledPendingTasks();
            if (sender.outboundMessages().isEmpty()) Thread.yield();
        }
        double elapsed = (System.nanoTime() - start) / 1e6;
        System.out.printf("REPLICATION Packed+compact: 2-update wall-clock local flush %.3f ms (local event-loop polling)%n", elapsed);
        assertTrue(drainBytes(sender) > 0);
    }

    private int[] exchange(EmbeddedChannel sender, boolean batch) {
        EmbeddedChannel peer = channel(factory(batch ? "batch" : "single", PEER), null, 34567, false);
        MessageHandler handler = new MessageHandler();
        Handler echo = (ctx, message) -> {
            SyncResponse response = new SyncResponse();
            response.setUuid(message.getUuid());
            response.setResult(Result.SUCCESS);
            return response;
        };
        ReplicationReceiver receiver = batch ? new BatchReplicationReceiver(echo) : new ReplicationReceiver(echo);
        receiver.install(handler);
        peer.pipeline().addLast(handler);
        return new int[]{transfer(sender, peer), transfer(peer, sender)};
    }

    private static ReplicationFactory factory(String mode, String peers) {
        return ReplicationFactory.select(mode, null, "single", peers);
    }

    private EmbeddedChannel channel(ReplicationFactory factory, Node node, int port, boolean sender) {
        EmbeddedChannel channel = new EmbeddedChannel() {
            @Override protected SocketAddress remoteAddress0() { return new InetSocketAddress("127.0.0.1", port); }
        };
        channels.add(channel);
        channel.freezeTime();
        WireProtocolFactory.configured().install(channel.pipeline(), (encoder, decoder) -> {
            MessageCodecRegistry.registerCommon(encoder, decoder);
            if (factory != null) factory.registerBatchCodec(encoder, decoder);
        });
        if (sender) channel.pipeline().addLast(factory.createSender());
        if (node != null) {
            MessageHandler dispatch = new MessageHandler();
            factory.createReceiver(node).install(dispatch);
            channel.pipeline().addLast(dispatch);
        }
        return channel;
    }

    private static void wire(boolean packed) {
        System.setProperty("ripple.wire.packedFrame", Boolean.toString(packed));
        System.setProperty("ripple.wire.compact", Boolean.toString(packed));
        System.setProperty("ripple.wire.frameCompression", Boolean.toString(packed));
    }

    private static void restore(String property, String value) {
        if (value == null) System.clearProperty(property);
        else System.setProperty(property, value);
    }

    private static SyncRequest request(int i) {
        SyncRequest request = new SyncRequest();
        request.setUuid(UUID.randomUUID());
        request.setMessageUuid(UUID.randomUUID());
        request.setApplicationName("app");
        request.setKey("key");
        request.setOperationType("update");
        request.setValue("v" + i);
        request.setLastUpdate(new Date(100L + i));
        request.setLastUpdateServerId(7);
        request.setFromId(1);
        return request;
    }

    private static void tick(EmbeddedChannel channel) {
        channel.advanceTimeBy(BatchReplicationSender.MAX_WAIT_MILLIS, TimeUnit.MILLISECONDS);
        channel.runScheduledPendingTasks();
    }

    private static int transfer(EmbeddedChannel from, EmbeddedChannel to) {
        int count = 0;
        ByteBuf bytes;
        while ((bytes = from.readOutbound()) != null) {
            count += bytes.readableBytes();
            to.writeInbound(bytes);
        }
        from.checkException();
        to.checkException();
        return count;
    }

    private static int drainBytes(EmbeddedChannel from) {
        int count = 0;
        ByteBuf bytes;
        while ((bytes = from.readOutbound()) != null) {
            count += bytes.readableBytes();
            bytes.release();
        }
        return count;
    }
}
