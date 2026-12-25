package ripple.server.tcp.delivery;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.*;
import ripple.common.entity.*;
import ripple.common.tcp.*;
import ripple.common.tcp.message.*;
import ripple.server.core.Node;
import ripple.server.core.overlay.Overlay;
import ripple.server.helper.Api;
import ripple.server.tcp.NettyServer;
import ripple.server.tcp.replication.ReplicationFactory;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.Assert.*;

public class DeliveryProtocolTest {
    private final List<EmbeddedChannel> channels = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final Map<String, String> saved = new HashMap<>();
    private final String[] settings = {"ripple.delivery.mode", "ripple.delivery.peer.2", "ripple.delivery.peer.3",
            "ripple.sync.mode", "ripple.sync.batchPeers", "ripple.wire.packedFrame", "ripple.wire.compact"};
    @Before public void setup() {
        for (String key : settings) { saved.put(key, System.getProperty(key)); System.clearProperty(key); }
        System.setProperty("ripple.sync.batchPeers", "127.0.0.1:12345");
    }
    @After public void cleanup() {
        for (EmbeddedChannel channel : channels) channel.finishAndReleaseAll();
        for (Node node : nodes) { node.getExecutorService().shutdownNow(); node.getStorage().close(); }
        for (String key : settings) {
            if (saved.get(key) == null) System.clearProperty(key); else System.setProperty(key, saved.get(key));
        }
    }
    @Test public void configurationAndMatchedProducts() {
        assertEquals("unordered", DeliveryProtocolFactory.select(null, null, null).mode());
        assertEquals("key-ordered", DeliveryProtocolFactory.select(null, "key-ordered", "ordered").mode());
        assertEquals("ordered", DeliveryProtocolFactory.select("ordered", "unordered", "key-ordered").mode());
        for (String invalid : Arrays.asList("", "ORDERED", "typo")) {
            assertThrows(IllegalArgumentException.class, () -> DeliveryProtocolFactory.select(invalid, null, null));
        }
        System.setProperty("ripple.delivery.mode", "ordered");
        System.setProperty("ripple.delivery.peer.2", "key-ordered");
        assertEquals("key-ordered", DeliveryProtocolFactory.configured(2).mode());
        assertEquals("ordered", DeliveryProtocolFactory.configured(3).mode());
        System.setProperty("ripple.delivery.peer.2", "invalid");
        assertThrows(IllegalArgumentException.class, () -> DeliveryProtocolFactory.configured(2));
        DeliveryConfirmation confirmation = new OrderedDeliveryProtocolFactory().createConfirmation();
        assertTrue(confirmation.accepted(Result.SUCCESS)); assertTrue(confirmation.accepted(Result.DUPLICATED));
        assertFalse(confirmation.accepted(Result.STORAGE_FAILURE));
    }
    @Test public void modesDifferWhenPredecessorFailsAndTrackerRetries() {
        for (String mode : Arrays.asList("ordered", "unordered", "key-ordered")) {
            DeliverySender sender = DeliveryProtocolFactory.select(mode, null, null).createSender();
            EmbeddedChannel channel = rawSender();
            SyncRequest a = request("same", 1), b = request("same", 2), c = request("other", 3);
            AtomicInteger confirmed = new AtomicInteger();
            sender.submit(a, () -> channel, confirmed::incrementAndGet);
            sender.submit(b, () -> channel, confirmed::incrementAndGet);
            sender.submit(c, () -> channel, confirmed::incrementAndGet);
            List<SyncRequest> sent = outbound(channel);
            assertEquals(mode.equals("ordered") ? 1 : mode.equals("key-ordered") ? 2 : 3, sent.size());
            respond(channel, sent.get(0), Result.STORAGE_FAILURE);
            assertEquals(0, confirmed.get());
            sender.retry();
            List<SyncRequest> retried = outbound(channel);
            assertEquals(sent.size(), retried.size());
            assertEquals(a.getMessageUuid(), retried.get(0).getMessageUuid());
            if (!mode.equals("unordered")) {
                assertEquals(1, ((DeliveryRequest) retried.get(0)).sequence);
                for (SyncRequest entry : retried) assertNotEquals(b.getMessageUuid(), entry.getMessageUuid());
            }
            respond(channel, retried.get(0), Result.SUCCESS);
            assertEquals(1, confirmed.get());
            if (!mode.equals("unordered")) {
                SyncRequest next = channel.readOutbound();
                assertEquals(b.getMessageUuid(), next.getMessageUuid());
                assertEquals(2, ((DeliveryRequest) next).sequence);
            }
        }
    }
    @Test public void receiveRejectsGapsRetriesFailuresAndDeduplicatesLostAck() {
        for (String mode : Arrays.asList("ordered", "key-ordered")) {
            DeliveryReceiver receiver = DeliveryProtocolFactory.select(mode, null, null).createReceiver();
            UUID session = UUID.randomUUID();
            DeliveryRequest first = new DeliveryRequest(request("a", 1), mode, session, 1);
            DeliveryRequest second = new DeliveryRequest(request("a", 2), mode, session, 2);
            AtomicInteger applies = new AtomicInteger();
            assertEquals(Result.STORAGE_FAILURE, receiver.receive(second, () -> { fail("gap applied"); return Result.SUCCESS; }));
            assertEquals(Result.STORAGE_FAILURE, receiver.receive(first, () -> Result.STORAGE_FAILURE));
            assertEquals(Result.STORAGE_FAILURE, receiver.receive(second, () -> { fail("failed head bypassed"); return Result.SUCCESS; }));
            assertEquals(Result.SUCCESS, receiver.receive(first, () -> { applies.incrementAndGet(); return Result.SUCCESS; }));
            assertEquals(Result.DUPLICATED, receiver.receive(first, () -> { fail("lost ACK duplicate applied"); return Result.SUCCESS; }));
            assertEquals(Result.SUCCESS, receiver.receive(second, () -> { applies.incrementAndGet(); return Result.SUCCESS; }));
            assertEquals(2, applies.get());
            assertThrows(IllegalArgumentException.class, () -> new UnorderedDeliveryProtocolFactory().createReceiver().receive(first, () -> Result.SUCCESS));
        }
    }
    @Test public void keysUseApplicationNameAndDoNotShareFailedHead() {
        DeliveryReceiver receiver = new KeyOrderedDeliveryProtocolFactory().createReceiver();
        UUID session = UUID.randomUUID();
        SyncRequest a = request("bc", 1); a.setApplicationName("a");
        SyncRequest b = request("c", 2); b.setApplicationName("ab");
        assertEquals(Result.STORAGE_FAILURE, receiver.receive(new DeliveryRequest(a, "key-ordered", session, 1), () -> Result.STORAGE_FAILURE));
        assertEquals(Result.SUCCESS, receiver.receive(new DeliveryRequest(b, "key-ordered", session, 1), () -> Result.SUCCESS));
        assertEquals(Result.SUCCESS, receiver.receive(new DeliveryRequest(a, "key-ordered", session, 1), () -> Result.SUCCESS));
    }
    @Test public void orderedEnvelopeRoundTripsAllWireAndAggregationFamilies() {
        for (boolean packed : new boolean[]{false, true}) for (String aggregation : Arrays.asList("single", "batch")) {
            System.setProperty("ripple.wire.packedFrame", Boolean.toString(packed));
            System.setProperty("ripple.wire.compact", Boolean.toString(packed));
            System.setProperty("ripple.sync.mode", aggregation);
            EmbeddedChannel wire = wire(null), decoder = wire(null);
            for (String mode : Arrays.asList("ordered", "key-ordered")) {
                DeliverySender sender = DeliveryProtocolFactory.select(mode, null, null).createSender();
                sender.submit(request("key", 1), () -> wire, () -> {});
                transfer(wire, decoder);
                DeliveryRequest actual = decoder.readInbound();
                assertEquals(mode, actual.mode); assertEquals(1, actual.sequence);
                assertEquals("value1", actual.getValue()); assertEquals(1, actual.getFromId());
            }
        }
    }
    @Test public void realCommitEntryUsesIndependentPeerQueuesBeforeExecutorCanReorder() {
        System.setProperty("ripple.delivery.mode", "ordered");
        System.setProperty("ripple.delivery.peer.3", "key-ordered");
        List<NodeMetadata> targets = Arrays.asList(new NodeMetadata(2, "127.0.0.1", 2), new NodeMetadata(3, "127.0.0.1", 3));
        Node source = node(1, targetsOverlay(targets));
        source.setNodeList(targets);
        for (NodeMetadata target : targets) source.getHealthManager().getAliveMap().put(target, true);
        EmbeddedChannel b = rawSender(), c = rawSender();
        source.setApiServer(new NettyServer(source, "127.0.0.1", 1) {
            @Override public Channel findChannel(String address, int port) { return port == 2 ? b : c; }
        });
        assertTrue(source.put("app", "key", "first"));
        assertTrue(source.put("app", "key", "second"));
        DeliveryRequest b1 = b.readOutbound(), c1 = c.readOutbound();
        assertEquals("ordered", b1.mode); assertEquals("key-ordered", c1.mode);
        assertEquals("first", b1.getValue()); assertNull(b.readOutbound()); assertNull(c.readOutbound());
        respond(b, b1, Result.STORAGE_FAILURE);
        respond(c, c1, Result.SUCCESS);
        DeliveryRequest c2 = c.readOutbound();
        assertEquals("second", c2.getValue()); assertEquals(2, c2.sequence); assertNull(b.readOutbound());
        source.getTracker().retry();
        DeliveryRequest bRetry = b.readOutbound();
        assertEquals(b1.getMessageUuid(), bRetry.getMessageUuid()); assertEquals(1, bRetry.sequence);
        respond(b, bRetry, Result.SUCCESS);
        DeliveryRequest b2 = b.readOutbound(); assertEquals("second", b2.getValue()); assertEquals(2, b2.sequence);
    }
    @Test public void reconnectAndLostAckKeepSameSequenceThroughRealReceiverAndPersistence() {
        for (String mode : Arrays.asList("ordered", "key-ordered")) {
            Node receiver = node(2, null);
            DeliverySender sender = DeliveryProtocolFactory.select(mode, null, null).createSender();
            AtomicReference<EmbeddedChannel> active = new AtomicReference<>(wire(null));
            EmbeddedChannel incoming = wire(receiver);
            AtomicInteger acks = new AtomicInteger();
            SyncRequest first = request("key", 1), second = request("key", 2);
            sender.submit(first, active::get, acks::incrementAndGet);
            sender.submit(second, active::get, acks::incrementAndGet);
            transfer(active.get(), incoming);
            assertTrue(receiver.getStorage().getMessageService().exist(first.getMessageUuid()));
            assertFalse(receiver.getStorage().getMessageService().exist(second.getMessageUuid()));
            // Lose the persisted response and replace both socket endpoints, retaining node state.
            ByteBuf lost = incoming.readOutbound(); assertNotNull(lost); lost.release();
            active.get().close(); incoming.close();
            active.set(wire(null)); incoming = wire(receiver);
            sender.retry(); transfer(active.get(), incoming); transfer(incoming, active.get());
            assertEquals(1, acks.get());
            transfer(active.get(), incoming); transfer(incoming, active.get());
            assertEquals(2, acks.get()); assertEquals(0, sender.pendingCount());
            assertTrue(receiver.getStorage().getMessageService().exist(second.getMessageUuid()));
        }
    }
    @Test public void realReceiverDoesNotApplyOutOfOrderEnvelopeAndStorageFailureCanRetry() {
        AtomicBoolean fail = new AtomicBoolean(true);
        Node receiver = new Node(2, null, ":memory:", "127.0.0.1") {
            @Override public void updateCpuLoad(long delay) {}
            @Override public synchronized Result propagateDeliveryMessage(AbstractMessage message) {
                if (fail.getAndSet(false)) return Result.STORAGE_FAILURE;
                return super.propagateDeliveryMessage(message);
            }
        };
        configureNode(receiver);
        EmbeddedChannel sender = wire(null), peer = wire(receiver);
        UUID session = UUID.randomUUID();
        DeliveryRequest first = new DeliveryRequest(request("key", 1), "ordered", session, 1);
        DeliveryRequest second = new DeliveryRequest(request("key", 2), "ordered", session, 2);
        sender.writeOutbound(second); transfer(sender, peer); transfer(peer, sender);
        assertEquals(Result.STORAGE_FAILURE, ((SyncResponse) sender.readInbound()).getResult());
        sender.writeOutbound(first); transfer(sender, peer); transfer(peer, sender);
        assertEquals(Result.STORAGE_FAILURE, ((SyncResponse) sender.readInbound()).getResult());
        sender.writeOutbound(second); transfer(sender, peer); transfer(peer, sender);
        assertEquals(Result.STORAGE_FAILURE, ((SyncResponse) sender.readInbound()).getResult());
        assertFalse(receiver.getStorage().getMessageService().exist(second.getMessageUuid()));
        sender.writeOutbound(first); transfer(sender, peer); transfer(peer, sender);
        assertEquals(Result.SUCCESS, ((SyncResponse) sender.readInbound()).getResult());
        sender.writeOutbound(second); transfer(sender, peer); transfer(peer, sender);
        assertEquals(Result.SUCCESS, ((SyncResponse) sender.readInbound()).getResult());
    }
    @Test public void boundedPendingDoesNotCreateSequenceHole() {
        DeliverySender sender = new OrderedDeliveryProtocolFactory().createSender();
        for (int i = 0; i < DeliverySender.LIMIT; i++) sender.submit(request("key", i), () -> null, () -> {});
        assertFalse(sender.hasCapacity());
        assertThrows(IllegalStateException.class, () -> sender.submit(request("key", 9999), () -> null, () -> {}));
        assertEquals(DeliverySender.LIMIT, sender.pendingCount());
    }
    @Test public void mixedModesUseDirectEnvelopesAndDoNotForwardAtReceiver() {
        System.setProperty("ripple.delivery.mode", "unordered");
        System.setProperty("ripple.delivery.peer.2", "ordered");
        List<NodeMetadata> targets = Arrays.asList(new NodeMetadata(2, "127.0.0.1", 2), new NodeMetadata(3, "127.0.0.1", 3));
        Node source = node(1, targetsOverlay(targets)); source.setNodeList(targets);
        EmbeddedChannel b = wire(null), c = wire(null);
        source.setApiServer(new NettyServer(source, "127.0.0.1", 1) {
            @Override public Channel findChannel(String address, int port) { return port == 2 ? b : c; }
        });
        Node receiver = node(3, new Overlay() {
            @Override public void buildOverlay(List<NodeMetadata> nodes) {}
            @Override public List<NodeMetadata> calculateNodesToCollectAck(AbstractMessage message) { return Collections.emptyList(); }
            @Override public List<NodeMetadata> calculateNodesToSync(AbstractMessage message, NodeMetadata source, NodeMetadata from, NodeMetadata current) {
                fail("delivery envelope must not re-enter overlay forwarding"); return Collections.emptyList();
            }
        });
        EmbeddedChannel incoming = wire(receiver);
        assertTrue(source.put("app", "key", "mixed"));
        EmbeddedChannel inspect = wire(null); transfer(b, inspect);
        assertEquals("ordered", ((DeliveryRequest) inspect.readInbound()).mode);
        transfer(c, incoming); transfer(incoming, c);
        assertEquals("mixed", receiver.getWithValue("app", "key").getValue());
    }
    @Test public void orderedReceiverRunsStorageOutsideNetworkThread() throws Exception {
        AtomicReference<Thread> storageThread = new AtomicReference<>();
        CountDownLatch applied = new CountDownLatch(1);
        Node receiver = new Node(2, null, ":memory:", "127.0.0.1") {
            @Override public void updateCpuLoad(long delay) {}
            @Override public synchronized Result propagateDeliveryMessage(AbstractMessage message) {
                storageThread.set(Thread.currentThread());
                try { return super.propagateDeliveryMessage(message); }
                finally { applied.countDown(); }
            }
        };
        nodes.add(receiver);
        EmbeddedChannel sender = wire(null), incoming = wire(receiver);
        sender.writeOutbound(new DeliveryRequest(request("key", 1), "ordered", UUID.randomUUID(), 1));
        transfer(sender, incoming);
        assertTrue(applied.await(3, TimeUnit.SECONDS));
        assertNotEquals(Thread.currentThread(), storageThread.get());
    }
    @Test public void registeredExtensionUsesFactoryProductsThroughManagerCodecAndAck() throws Exception {
        // A fourth family partitions by application, sharing the sequencing engine without editing it.
        AtomicInteger sending = new AtomicInteger(), receiving = new AtomicInteger(), factories = new AtomicInteger();
        DeliveryConfirmation confirmation = new DeliveryConfirmation();
        DeliveryProtocolFactory extension = new DeliveryProtocolFactory() {
            @Override public String mode() { return "application-ordered"; }
            @Override public int wireId() { return 37; }
            @Override public DeliveryConfirmation createConfirmation() { factories.incrementAndGet(); return confirmation; }
            @Override public DeliverySender createSender(Executor executor) {
                return new SequencedDeliverySender(this, request -> {
                    sending.incrementAndGet(); return request.getApplicationName();
                }, createConfirmation(), executor);
            }
            @Override public DeliveryReceiver createReceiver() {
                DeliveryReceiver delegate = new SequencedDeliveryReceiver(wireId(), SyncRequest::getApplicationName, createConfirmation());
                return new DeliveryReceiver(wireId()) {
                    @Override public Result receive(SyncRequest request, java.util.function.Supplier<Result> apply) {
                        receiving.incrementAndGet(); return delegate.receive(request, apply);
                    }
                };
            }
        };
        List<DeliveryProtocolFactory> registered = new ArrayList<>(DeliveryProtocols.defaults().factories());
        registered.add(extension);
        DeliveryProtocols protocols = new DeliveryProtocols(registered);
        Node source = node(1, null);
        source.setNodeList(Collections.singletonList(new NodeMetadata(2, "127.0.0.1", 2)));
        System.setProperty("ripple.delivery.peer.2", extension.mode());
        DeliveryManager manager = new DeliveryManager(source, protocols);
        EmbeddedChannel outgoing = rawSender();
        AtomicReference<DeliveryConfirmation> actualConfirmation = new AtomicReference<>();
        outgoing.pipeline().addLast(new io.netty.channel.ChannelOutboundHandlerAdapter() {
            @Override public void write(io.netty.channel.ChannelHandlerContext ctx, Object message,
                                        io.netty.channel.ChannelPromise promise) throws Exception {
                java.lang.reflect.Field field = message.getClass().getDeclaredField("confirmation");
                field.setAccessible(true); actualConfirmation.set((DeliveryConfirmation) field.get(message));
                ctx.write(message, promise);
            }
        });
        source.setApiServer(new NettyServer(source, "127.0.0.1", 1) {
            @Override public Channel findChannel(String address, int port) { return outgoing; }
        });
        manager.submit(new UpdateMessage("app", "a", "one", new Date(1), 1), 2);
        manager.submit(new UpdateMessage("app", "b", "two", new Date(2), 1), 2);
        manager.submit(new UpdateMessage("other", "a", "three", new Date(3), 1), 2);
        List<SyncRequest> sent = outbound(outgoing);
        assertEquals(2, sent.size()); // different keys in one application still share the failed head
        assertEquals(3, sending.get()); assertEquals(2, factories.get());
        assertSame(confirmation, actualConfirmation.get()); // the actual transport Attempt carries the factory product
        DeliveryCodec codec = new DeliveryCodec(protocols);
        Node receiverNode = node(3, null);
        DeliveryManager receiverManager = new DeliveryManager(receiverNode, protocols);
        MessageHandler handler = new MessageHandler(); receiverManager.install(handler);
        EmbeddedChannel incoming = new EmbeddedChannel(handler); channels.add(incoming);
        ByteBuf bytes = io.netty.buffer.Unpooled.buffer();
        try {
            codec.encode(sent.get(0), bytes);
            assertEquals(MessageType.DELIVERY_REQUEST.getValue(), bytes.readByte());
            DeliveryRequest decoded = (DeliveryRequest) codec.decode(bytes, MessageType.DELIVERY_REQUEST);
            assertEquals(37, decoded.protocolId); assertEquals(extension.mode(), decoded.mode);
            incoming.writeInbound(decoded);
            SyncResponse response = incoming.readOutbound();
            assertEquals(Result.SUCCESS, response.getResult()); assertEquals(1, receiving.get());
            assertTrue(receiverNode.getStorage().getMessageService().exist(decoded.getMessageUuid()));
            outgoing.writeInbound(response);
            DeliveryRequest next = outgoing.readOutbound();
            assertEquals("b", next.getKey()); assertEquals(2, next.sequence);
        } finally { bytes.release(); }
        assertThrows(IllegalArgumentException.class, () -> new DeliveryManager(source).receive(
                (DeliveryRequest) sent.get(0), () -> { fail("unknown protocol applied"); return Result.SUCCESS; }));
    }
    @Test public void registryRejectsAmbiguousNamesIdsAndUnknownWireValues() {
        assertEquals(0, DeliveryProtocols.defaults().named("unordered").wireId());
        assertEquals(1, DeliveryProtocols.defaults().named("ordered").wireId());
        assertEquals(2, DeliveryProtocols.defaults().named("key-ordered").wireId());
        for (DeliveryProtocolFactory original : DeliveryProtocols.defaults().factories()) {
            DeliveryProtocolFactory sameName = alias(original.mode(), 99);
            DeliveryProtocolFactory sameId = alias("new-mode", original.wireId());
            assertThrows(IllegalArgumentException.class, () -> new DeliveryProtocols(Arrays.asList(original, sameName)));
            assertThrows(IllegalArgumentException.class, () -> new DeliveryProtocols(Arrays.asList(original, sameId)));
        }
        assertThrows(IllegalArgumentException.class, () -> new DeliveryProtocols(Collections.singletonList(alias("bad", 256))));
        ByteBuf unknown = io.netty.buffer.Unpooled.buffer().writeByte(255);
        try {
            assertThrows(IllegalArgumentException.class, () -> new DeliveryCodec().decode(unknown, MessageType.DELIVERY_REQUEST));
        } finally { unknown.release(); }
        assertThrows(IllegalArgumentException.class, () -> new DeliveryRequest(request("a", 1), 255, UUID.randomUUID(), 1));
        ByteBuf output = io.netty.buffer.Unpooled.buffer();
        try {
            DeliveryRequest mismatched = new DeliveryRequest(request("a", 1), alias("wrong-name", 1), UUID.randomUUID(), 1);
            assertThrows(IllegalArgumentException.class, () -> new DeliveryCodec().encode(mismatched, output));
            assertEquals(0, output.readableBytes());
            DeliveryRequest unregistered = new DeliveryRequest(request("a", 1), alias("unregistered", 99), UUID.randomUUID(), 1);
            assertThrows(IllegalArgumentException.class, () -> new DeliveryCodec().encode(unregistered, output));
        } finally { output.release(); }
    }
    @Test public void allRegisteredFamiliesPreserveWireIdsAndMatchingReceiverValidation() {
        for (DeliveryProtocolFactory factory : DeliveryProtocols.defaults().factories()) {
            DeliveryRequest request = new DeliveryRequest(request("a", 1), factory, UUID.randomUUID(), 1);
            ByteBuf bytes = io.netty.buffer.Unpooled.buffer();
            try {
                DeliveryCodec codec = new DeliveryCodec(); codec.encode(request, bytes);
                assertEquals(MessageType.DELIVERY_REQUEST.getValue(), bytes.readByte());
                assertEquals(factory.wireId(), bytes.getUnsignedByte(bytes.readerIndex()));
                DeliveryRequest decoded = (DeliveryRequest) codec.decode(bytes, MessageType.DELIVERY_REQUEST);
                assertEquals(factory.mode(), decoded.mode); assertEquals(factory.wireId(), decoded.protocolId);
                assertEquals(Result.SUCCESS, factory.createReceiver().receive(decoded, () -> Result.SUCCESS));
                for (DeliveryProtocolFactory other : DeliveryProtocols.defaults().factories()) {
                    if (other != factory) assertThrows(IllegalArgumentException.class,
                            () -> other.createReceiver().receive(decoded, () -> Result.SUCCESS));
                }
            } finally { bytes.release(); }
        }
    }
    @Test public void trackedRecoveryIsPolymorphicAndNeverReconstructsSequencedStreams() {
        for (DeliveryProtocolFactory factory : DeliveryProtocols.defaults().factories()) {
            DeliverySender sender = factory.createSender();
            AtomicInteger resubmits = new AtomicInteger(), missing = new AtomicInteger();
            sender.retryTracked(UUID.randomUUID(), resubmits::incrementAndGet, missing::incrementAndGet);
            assertEquals(sender.requiresDirectDelivery() ? 0 : 1, resubmits.get());
            assertEquals(sender.requiresDirectDelivery() ? 1 : 0, missing.get());
            SyncRequest first = request("key", 1);
            sender.submit(first, () -> null, () -> {});
            sender.retryTracked(first.getMessageUuid(), resubmits::incrementAndGet, missing::incrementAndGet);
            assertEquals(1, sender.pendingCount());
            assertEquals(sender.requiresDirectDelivery() ? 0 : 2, resubmits.get());
            assertEquals(sender.requiresDirectDelivery() ? 1 : 0, missing.get());
        }
    }
    private static DeliveryProtocolFactory alias(String name, int id) {
        return new DeliveryProtocolFactory() {
            @Override public String mode() { return name; }
            @Override public int wireId() { return id; }
            @Override public DeliverySender createSender(Executor executor) { throw new UnsupportedOperationException(); }
            @Override public DeliveryReceiver createReceiver() { throw new UnsupportedOperationException(); }
        };
    }
    private EmbeddedChannel rawSender() {
        EmbeddedChannel channel = new EmbeddedChannel(ReplicationFactory.configured().createSender());
        channels.add(channel); return channel;
    }
    private EmbeddedChannel wire(Node receiver) {
        EmbeddedChannel channel = new EmbeddedChannel() {
            @Override protected SocketAddress remoteAddress0() { return new InetSocketAddress("127.0.0.1", 12345); }
        };
        channels.add(channel);
        ReplicationFactory replication = ReplicationFactory.configured();
        WireProtocolFactory.configured().install(channel.pipeline(), (encoder, decoder) -> {
            MessageCodecRegistry.registerCommon(encoder, decoder);
            replication.registerBatchCodec(encoder, decoder); DeliveryCodec.register(encoder, decoder);
        });
        channel.pipeline().addLast(replication.createSender());
        if (receiver != null) {
            MessageHandler handler = new MessageHandler();
            replication.createReceiver(receiver).install(handler); receiver.getDeliveryManager().install(handler);
            channel.pipeline().addLast(handler);
        }
        return channel;
    }
    private Node node(int id, Overlay overlay) {
        Node node = new Node(id, overlay, ":memory:", "127.0.0.1") { @Override public void updateCpuLoad(long delay) {} };
        configureNode(node); return node;
    }
    private void configureNode(Node node) {
        nodes.add(node); node.getExecutorService().shutdownNow();
        node.setExecutorService(new AbstractExecutorService() {
            private boolean stopped;
            @Override public void execute(Runnable task) { task.run(); }
            @Override public void shutdown() { stopped = true; }
            @Override public List<Runnable> shutdownNow() { stopped = true; return Collections.emptyList(); }
            @Override public boolean isShutdown() { return stopped; }
            @Override public boolean isTerminated() { return stopped; }
            @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return stopped; }
        });
    }
    private static SyncRequest request(String key, int value) {
        return Api.syncRequest(new UpdateMessage("app", key, "value" + value, new Date(value), 1), 1);
    }
    private static void respond(EmbeddedChannel channel, SyncRequest request, Result result) {
        SyncResponse response = new SyncResponse(); response.setUuid(request.getUuid()); response.setResult(result);
        channel.writeInbound(response);
    }
    private static List<SyncRequest> outbound(EmbeddedChannel channel) {
        List<SyncRequest> result = new ArrayList<>(); SyncRequest request;
        while ((request = channel.readOutbound()) != null) result.add(request);
        return result;
    }
    private static void transfer(EmbeddedChannel from, EmbeddedChannel to) {
        Object message; while ((message = from.readOutbound()) != null) to.writeInbound(message);
    }
    private static Overlay targetsOverlay(List<NodeMetadata> targets) {
        return new Overlay() {
            @Override public void buildOverlay(List<NodeMetadata> ignored) {}
            @Override public List<NodeMetadata> calculateNodesToSync(AbstractMessage message, NodeMetadata source, NodeMetadata from, NodeMetadata current) { return targets; }
            @Override public List<NodeMetadata> calculateNodesToCollectAck(AbstractMessage message) { return targets; }
        };
    }
}
