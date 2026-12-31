package ripple.client.core.tcp;

import bench.Bridge;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.socket.SocketChannel;
import ripple.client.RippleClient;
import ripple.client.core.tcp.handler.DeleteResponseHandler;
import ripple.client.core.tcp.handler.DispatchRequestHandler;
import ripple.client.core.tcp.handler.GetClientListResponseHandler;
import ripple.client.core.tcp.handler.GetResponseHandler;
import ripple.client.core.tcp.handler.IncrementalUpdateResponseHandler;
import ripple.client.core.tcp.handler.PutResponseHandler;
import ripple.client.core.tcp.handler.SubscribeResponseHandler;
import ripple.client.core.tcp.handler.SyncRequestHandler;
import ripple.client.core.tcp.handler.SyncResponseHandler;
import ripple.client.core.tcp.handler.SystemInfoResponseHandler;
import ripple.client.core.tcp.handler.UnsubscribeResponseHandler;
import ripple.common.tcp.Handler;
import ripple.common.tcp.Message;
import ripple.common.tcp.MessageCodecRegistry;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.WireProtocolFactory;
import ripple.common.tcp.handler.HeartbeatRequestHandler;

/**
 * 测试观察版客户端 pipeline：与 发行包的 ClientChannelInitializer 注册完全相同的
 * 处理器，只在四个需要观测的处理器返回后通知 bench.Bridge。它不改动 Ripple 源码或 JAR；
 * 测试 driver 的 classpath 把本类放在客户端 JAR 之前，仅替换测试进程中的装配类。
 */
public class ClientChannelInitializer extends ChannelInitializer<SocketChannel> {
    private final RippleClient rippleClient;

    public ClientChannelInitializer(RippleClient rippleClient) {
        this.rippleClient = rippleClient;
    }

    private static void observe(MessageHandler messageHandler, MessageType type, Handler original) {
        messageHandler.registerHandler(type, (ChannelHandlerContext ctx, Message message) -> {
            Message result = original.handle(ctx, message);
            Bridge.afterMessage(ctx.channel(), message, result);
            return result;
        });
    }

    @Override
    protected void initChannel(SocketChannel socketChannel) {
        ChannelPipeline pipeline = socketChannel.pipeline();
        MessageHandler messageHandler = new ClientMessageHandler();
        WireProtocolFactory.configured().install(pipeline, MessageCodecRegistry::registerCommon);
        pipeline.addLast(messageHandler);

        messageHandler.registerHandler(MessageType.HEARTBEAT_REQUEST, new HeartbeatRequestHandler());
        observe(messageHandler, MessageType.SYNC_REQUEST, new SyncRequestHandler(rippleClient));
        messageHandler.registerHandler(MessageType.SYNC_RESPONSE, new SyncResponseHandler(rippleClient));
        messageHandler.registerHandler(MessageType.GET_RESPONSE, new GetResponseHandler(rippleClient));
        observe(messageHandler, MessageType.PUT_RESPONSE, new PutResponseHandler(rippleClient));
        messageHandler.registerHandler(MessageType.DELETE_RESPONSE, new DeleteResponseHandler(rippleClient));
        messageHandler.registerHandler(MessageType.INCREMENTAL_UPDATE_RESPONSE,
                new IncrementalUpdateResponseHandler(rippleClient));
        observe(messageHandler, MessageType.SUBSCRIBE_RESPONSE, new SubscribeResponseHandler(rippleClient));
        messageHandler.registerHandler(MessageType.UNSUBSCRIBE_RESPONSE,
                new UnsubscribeResponseHandler(rippleClient));
        observe(messageHandler, MessageType.DISPATCH_REQUEST, new DispatchRequestHandler(rippleClient));
        messageHandler.registerHandler(MessageType.GET_CLIENT_LIST_RESPONSE,
                new GetClientListResponseHandler(rippleClient));
        messageHandler.registerHandler(MessageType.SYSTEM_INFO_RESPONSE, new SystemInfoResponseHandler(rippleClient));
    }
}
