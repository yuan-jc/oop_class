package ripple.client.core.tcp;

import io.netty.channel.Channel;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.concurrent.ImmediateEventExecutor;
import org.junit.After;
import org.junit.Test;

import java.net.ConnectException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ClientConnectionManagerTest {
    private final ExpirableChannel first = new ExpirableChannel();
    private final EmbeddedChannel second = new EmbeddedChannel();
    private final ChannelPromise firstAttempt = new DefaultChannelPromise(first, ImmediateEventExecutor.INSTANCE);
    private final AtomicInteger attempts = new AtomicInteger();
    private final ClientConnectionManager<String> manager = new ClientConnectionManager<>((address, port) ->
            attempts.getAndIncrement() == 0 ? firstAttempt : second.newSucceededFuture());

    @After
    public void closeChannels() {
        first.finishAndReleaseAll();
        second.finishAndReleaseAll();
    }

    @Test
    public void overlappingRequestsSharePendingConnectionAndOnlySuccessIsCached() {
        CompletableFuture<Channel> a = connect();
        CompletableFuture<Channel> b = connect();
        CompletableFuture<Channel> cancelled = connect();
        assertTrue(cancelled.cancel(false));
        assertFalse(a.isDone());
        assertFalse(b.isDone());
        assertTrue(manager.getConnections().isEmpty());
        assertEquals(1, attempts.get());

        firstAttempt.setSuccess();
        assertSame(first, a.join());
        assertSame(first, b.join());
        assertSame(first, connect().join());
        assertEquals(1, attempts.get());
    }

    @Test
    public void refusedConnectionIsNotCachedAndCanBeRetried() {
        CompletableFuture<Channel> pending = connect();
        ConnectException refused = new ConnectException("Connection refused");
        firstAttempt.setFailure(refused);
        CompletionException failure = assertThrows(CompletionException.class, pending::join);
        assertTrue(failure.getCause().getMessage().contains("localhost:8123"));
        assertSame(refused, failure.getCause().getCause());
        assertTrue(manager.getConnections().isEmpty());

        assertSame(second, connect().join());
        assertEquals(2, attempts.get());
    }

    @Test
    public void staleChannelIsReplacedAndItsLateCloseDoesNotRemoveReplacement() {
        firstAttempt.setSuccess();
        assertSame(first, connect().join());
        first.expired = true; // Observe an inactive channel before processing its close event.
        assertSame(second, connect().join());
        first.close();
        assertSame(second, manager.getConnections().get("peer"));
        second.close();
        assertTrue(manager.getConnections().isEmpty());
    }

    private CompletableFuture<Channel> connect() {
        return manager.connect("peer", "localhost", 8123);
    }

    private static final class ExpirableChannel extends EmbeddedChannel {
        private boolean expired;

        @Override
        public boolean isActive() {
            return !expired && super.isActive();
        }
    }
}
