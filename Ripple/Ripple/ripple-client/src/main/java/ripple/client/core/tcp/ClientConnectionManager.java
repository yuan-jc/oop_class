package ripple.client.core.tcp;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Owns reusable outbound connections for one peer role. */
public final class ClientConnectionManager<K> {
    @FunctionalInterface
    public interface Connector {
        ChannelFuture connect(String address, int port);
    }

    private final Connector connector;
    private final ConcurrentMap<K, Channel> connections = new ConcurrentHashMap<>();
    private final ConcurrentMap<K, CompletableFuture<Channel>> connecting = new ConcurrentHashMap<>();

    public ClientConnectionManager(Connector connector) {
        this.connector = connector;
    }

    public Map<K, Channel> getConnections() {
        return connections;
    }

    public CompletableFuture<Channel> connect(K peer, String address, int port) {
        Channel cached = findActive(peer);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }

        CompletableFuture<Channel> attempt = new CompletableFuture<>();
        CompletableFuture<Channel> existing = connecting.putIfAbsent(peer, attempt);
        if (existing != null) {
            return existing.thenApply(channel -> channel);
        }

        // The previous attempt may have published a channel before we claimed the slot.
        cached = findActive(peer);
        if (cached != null) {
            connecting.remove(peer, attempt);
            attempt.complete(cached);
            return attempt;
        }

        try {
            ChannelFuture future = connector.connect(address, port);
            future.addListener(ignored -> {
                if (future.isSuccess() && future.channel().isActive()) {
                    Channel channel = future.channel();
                    connections.put(peer, channel);
                    channel.closeFuture().addListener(closed -> connections.remove(peer, channel));
                    connecting.remove(peer, attempt);
                    attempt.complete(channel);
                } else {
                    future.channel().close();
                    fail(peer, address, port, attempt, future.cause());
                }
            });
        } catch (RuntimeException cause) {
            fail(peer, address, port, attempt, cause);
        }
        // A caller cancelling its own future must not cancel other callers' attempt.
        return attempt.thenApply(channel -> channel);
    }

    private Channel findActive(K peer) {
        Channel channel = connections.get(peer);
        if (channel != null) {
            if (channel.isActive()) {
                return channel;
            }
            connections.remove(peer, channel);
        }
        return null;
    }

    private void fail(K peer, String address, int port, CompletableFuture<Channel> attempt, Throwable cause) {
        connecting.remove(peer, attempt);
        attempt.completeExceptionally(new IllegalStateException("Could not connect to " + address + ":" + port, cause));
    }
}
