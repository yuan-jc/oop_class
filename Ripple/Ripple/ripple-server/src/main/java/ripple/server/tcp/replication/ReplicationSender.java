package ripple.server.tcp.replication;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.concurrent.ScheduledFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import ripple.common.tcp.message.SyncResponse;

import java.nio.channels.ClosedChannelException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** One sender per connection. All mutable state is confined to its event loop. */
public abstract class ReplicationSender extends ChannelDuplexHandler {
    private static final int ACK_TIMEOUT_SECONDS = 5;
    private static final int MAX_IN_FLIGHT = 4096;
    private static final Logger LOGGER = LoggerFactory.getLogger(ReplicationSender.class);
    private final Map<UUID, Attempt> inFlight = new HashMap<>();

    public static void send(Channel channel, SyncRequest request, Runnable confirmed) {
        send(channel, request, ripple.server.tcp.delivery.DeliveryProtocolFactory.configuredDefault().createConfirmation(), confirmed);
    }
    public static void send(Channel channel, SyncRequest request,
                            ripple.server.tcp.delivery.DeliveryConfirmation confirmation, Runnable confirmed) {
        channel.writeAndFlush(new Attempt(request, confirmation, confirmed));
    }

    @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
        if (!(message instanceof Attempt)) {
            ctx.write(message, promise);
            return;
        }
        Attempt attempt = (Attempt) message;
        if (!ctx.channel().isActive() || inFlight.size() >= MAX_IN_FLIGHT) {
            promise.tryFailure(!ctx.channel().isActive() ? new ClosedChannelException()
                    : new IllegalStateException("Too many unconfirmed replication requests"));
            return; // Tracker still owns the retry
        }
        attempt.promise = promise;
        UUID id = attempt.request.getUuid();
        forget(id); // retry of the same logical attempt must cancel its old timeout
        inFlight.put(id, attempt);
        attempt.timeout = ctx.executor().schedule(() -> forget(id), ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        promise.addListener(result -> { if (!result.isSuccess()) forget(id); });

        sendAttempt(ctx, attempt);
    }

    protected abstract void sendAttempt(ChannelHandlerContext ctx, Attempt attempt);

    @Override public void channelRead(ChannelHandlerContext ctx, Object message) {
        if (message instanceof SyncResponse) {
            SyncResponse response = (SyncResponse) message;
            Attempt attempt = forget(response.getUuid());
            if (attempt != null) {
                if (attempt.confirmation.accepted(response.getResult())) {
                    try {
                        attempt.confirmed.run();
                    } catch (RuntimeException failure) {
                        LOGGER.warn("Could not record replication ACK for {}", attempt.request.getMessageUuid(), failure);
                    }
                }
                return;
            }
        }
        ctx.fireChannelRead(message);
    }

    private Attempt forget(UUID id) {
        Attempt attempt = inFlight.remove(id);
        if (attempt != null) attempt.timeout.cancel(false);
        return attempt;
    }

    @Override public void channelInactive(ChannelHandlerContext ctx) {
        for (Attempt attempt : inFlight.values()) attempt.timeout.cancel(false);
        inFlight.clear();
        ctx.fireChannelInactive();
    }

    static final class Attempt {
        final SyncRequest request;
        final Runnable confirmed;
        final ripple.server.tcp.delivery.DeliveryConfirmation confirmation;
        ChannelPromise promise;
        ScheduledFuture<?> timeout;

        Attempt(SyncRequest request, ripple.server.tcp.delivery.DeliveryConfirmation confirmation, Runnable confirmed) {
            this.request = request;
            this.confirmation = java.util.Objects.requireNonNull(confirmation);
            this.confirmed = confirmed;
        }
    }
}
