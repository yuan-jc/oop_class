package ripple.server.tcp.replication;

import io.netty.channel.ChannelHandlerContext;

final class SingleReplicationSender extends ReplicationSender {
    @Override protected void sendAttempt(ChannelHandlerContext ctx, Attempt attempt) {
        ctx.writeAndFlush(attempt.request, attempt.promise);
    }
}
