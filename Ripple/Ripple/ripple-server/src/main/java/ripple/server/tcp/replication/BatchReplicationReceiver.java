package ripple.server.tcp.replication;

import io.netty.channel.ChannelHandlerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ripple.common.tcp.Handler;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import ripple.common.tcp.message.SyncResponse;

/** Unwrap the envelope and apply each request independently, in wire order. */
final class BatchReplicationReceiver extends ReplicationReceiver {
    private static final Logger LOGGER = LoggerFactory.getLogger(BatchReplicationReceiver.class);

    BatchReplicationReceiver(Handler single) { super(single); }

    @Override public void install(MessageHandler handler) {
        super.install(handler);
        handler.registerHandler(MessageType.SYNC_BATCH_REQUEST, (ctx, message) -> {
            receiveBatch(ctx, (SyncBatch) message);
            return null;
        });
    }

    private void receiveBatch(ChannelHandlerContext ctx, SyncBatch request) {
        for (SyncRequest entry : request.entries) {
            SyncResponse response;
            try {
                response = (SyncResponse) single.handle(ctx, entry);
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not apply SYNC batch entry {}", entry.getMessageUuid(), failure);
                response = new SyncResponse();
                response.setUuid(entry.getUuid());
                response.setResult(Result.STORAGE_FAILURE);
            }
            ctx.write(response);
        }
        ctx.flush();
    }
}
