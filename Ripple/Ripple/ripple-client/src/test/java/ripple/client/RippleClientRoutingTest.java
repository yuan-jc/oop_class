package ripple.client;

import io.netty.channel.ChannelFuture;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.junit.After;
import org.junit.Test;
import ripple.client.core.LoadBalancedSelector;
import ripple.client.core.NodeSelector;
import ripple.common.entity.Item;
import ripple.common.entity.NodeMetadata;
import ripple.common.tcp.message.SubscribeRequest;
import ripple.common.tcp.message.UnsubscribeRequest;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class RippleClientRoutingTest {
    private final NodeMetadata a = new NodeMetadata(1, "localhost", 8001);
    private final NodeMetadata b = new NodeMetadata(2, "localhost", 8002);
    private final Item item = new Item("app", "key");
    private final EmbeddedChannel aChannel = new EmbeddedChannel();
    private final EmbeddedChannel bChannel = new EmbeddedChannel();
    private RippleClient client;

    @After
    public void closeResources() {
        aChannel.finishAndReleaseAll();
        bChannel.finishAndReleaseAll();
        if (client != null) {
            client.getStorage().close();
        }
    }

    @Test
    public void legacySelectorLambdaSelectsOncePerKey() {
        AtomicInteger selections = new AtomicInteger();
        createClient((app, key, nodes) -> {
            selections.incrementAndGet();
            return a;
        });
        assertSame(aChannel, client.findOrConnectToServer("app", "key"));
        assertSame(aChannel, client.findOrConnectToServer("app", "key"));
        assertEquals(1, selections.get());
        assertEquals(a, client.getMappingCache().get(item));
    }

    @Test
    public void noCpuSampleOrCpuAtThresholdDoesNotInvalidateCachedRoute() {
        createClient(new LoadBalancedSelector((app, key, nodes) -> Collections.singletonList(a), 0.5, 0.8));
        assertSame(aChannel, client.findOrConnectToServer("app", "key"));
        client.getMappingCache().put(item, b);
        assertSame(bChannel, client.findOrConnectToServer("app", "key"));
        client.getServerCpuUsage().put(b, 0.8);
        assertSame(bChannel, client.findOrConnectToServer("app", "key"));
        assertEquals(b, client.getMappingCache().get(item));
    }

    @Test
    public void reselectionUsesNewChannelOnTheSameRequest() {
        setUpSwitchFromAToB();
        assertSame(bChannel, client.findOrConnectToServer("app", "key"));
        assertEquals(b, client.getMappingCache().get(item));
        assertSame(bChannel, client.findOrConnectToServer("app", "key"));
    }

    @Test
    public void unsubscribeUsesTheSubscriptionOwnerAfterAnOrdinaryRouteChange() {
        setUpSwitchFromAToB();
        RecordingChannel first = new RecordingChannel(a.getPort());
        RecordingChannel second = new RecordingChannel(b.getPort());
        try {
            client.getServerConnections().put(a, first);
            client.getServerConnections().put(b, second);
            client.setRunning(true);

            client.subscribe("app", "key");
            assertEquals(b, client.getSubscriptions().get(item));
            assertTrue(second.messages.get(0) instanceof SubscribeRequest);

            client.getMappingCache().put(item, a);
            client.getServerCpuUsage().put(a, 0.7);
            assertSame(first, client.findOrConnectToServer("app", "key"));
            client.unsubscribe("app", "key");
            assertTrue(first.messages.isEmpty());
            assertEquals(2, second.messages.size());
            assertTrue(second.messages.get(1) instanceof UnsubscribeRequest);
            assertNull(client.getSubscriptions().get(item));
            assertEquals(a, client.getMappingCache().get(item));
        } finally {
            first.unsafe().closeForcibly();
            second.unsafe().closeForcibly();
        }
    }

    private void setUpSwitchFromAToB() {
        // A single eligible candidate makes re-selection deterministic without changing production randomness.
        createClient(new LoadBalancedSelector((app, key, nodes) -> Collections.singletonList(b), 0.5, 0.8));
        client.getMappingCache().put(item, a);
        client.getServerCpuUsage().put(a, 0.9);
    }

    private void createClient(NodeSelector selector) {
        client = new RippleClient(Arrays.asList(a, b), selector, ":memory:", "127.0.0.1");
        client.getServerConnections().put(a, aChannel);
        client.getServerConnections().put(b, bChannel);
    }

    private static class RecordingChannel extends NioSocketChannel {
        private final InetSocketAddress remote;
        private final List<Object> messages = new ArrayList<>();

        private RecordingChannel(int port) {
            this.remote = new InetSocketAddress("127.0.0.1", port);
        }

        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        public InetSocketAddress localAddress() {
            return new InetSocketAddress("127.0.0.1", 9000);
        }

        @Override
        public InetSocketAddress remoteAddress() {
            return this.remote;
        }

        @Override
        public ChannelFuture writeAndFlush(Object message) {
            this.messages.add(message);
            return new DefaultChannelPromise(this, ImmediateEventExecutor.INSTANCE).setSuccess();
        }
    }
}
