// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.server.tcp;

import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.socket.SocketChannel;
import ripple.common.tcp.MessageCodecRegistry;
import ripple.common.tcp.MessageDecoder;
import ripple.common.tcp.MessageEncoder;
import ripple.common.tcp.WireProtocolFactory;
import ripple.server.tcp.replication.ReplicationFactory;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.handler.HeartbeatRequestHandler;
import ripple.server.tcp.decoder.AckRequestDecoder;
import ripple.server.tcp.decoder.AckResponseDecoder;
import ripple.server.tcp.encoder.AckRequestEncoder;
import ripple.server.tcp.encoder.AckResponseEncoder;
import ripple.server.tcp.handler.AckRequestHandler;
import ripple.server.tcp.handler.AckResponseHandler;
import ripple.server.tcp.handler.DeleteRequestHandler;
import ripple.server.tcp.handler.DispatchResponseHandler;
import ripple.server.tcp.handler.GetClientListRequestHandler;
import ripple.server.tcp.handler.GetRequestHandler;
import ripple.server.tcp.handler.HeartbeatResponseHandler;
import ripple.server.tcp.handler.IncrementalUpdateRequestHandler;
import ripple.server.tcp.handler.PutRequestHandler;
import ripple.server.tcp.handler.SubscribeRequestHandler;
import ripple.server.tcp.handler.SyncResponseHandler;
import ripple.server.tcp.handler.SystemInfoRequestHandler;
import ripple.server.tcp.handler.UnsubscribeRequestHandler;

/**
 * @author Zhen Tang
 */
public class ServerChannelInitializer extends ChannelInitializer<SocketChannel> {
    private NettyServer nettyServer;

    private NettyServer getNettyServer() {
        return nettyServer;
    }

    private void setNettyServer(NettyServer nettyServer) {
        this.nettyServer = nettyServer;
    }

    public ServerChannelInitializer(NettyServer nettyServer) {
        this.setNettyServer(nettyServer);
    }

    @Override
    protected void initChannel(SocketChannel socketChannel) {
        ChannelPipeline pipeline = socketChannel.pipeline();
        MessageHandler messageHandler = new ServerMessageHandler(this.getNettyServer());

        ReplicationFactory replication = getNettyServer().getNode().getReplicationFactory();
        WireProtocolFactory.configured().install(pipeline, (encoder, decoder) -> {
            registerCodecs(encoder, decoder);
            replication.registerBatchCodec(encoder, decoder);
            ripple.server.tcp.delivery.DeliveryCodec.register(encoder, decoder);
        });
        pipeline.addLast(replication.createSender(), messageHandler);
        replication.createReceiver(getNettyServer().getNode()).install(messageHandler);
        getNettyServer().getNode().getDeliveryManager().install(messageHandler);

        messageHandler.registerHandler(MessageType.HEARTBEAT_REQUEST, new HeartbeatRequestHandler());

        messageHandler.registerHandler(MessageType.HEARTBEAT_RESPONSE, new HeartbeatResponseHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.ACK_REQUEST, new AckRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.ACK_RESPONSE, new AckResponseHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.SYNC_RESPONSE, new SyncResponseHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.GET_REQUEST, new GetRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.PUT_REQUEST, new PutRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.DELETE_REQUEST, new DeleteRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.INCREMENTAL_UPDATE_REQUEST, new IncrementalUpdateRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.SUBSCRIBE_REQUEST, new SubscribeRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.UNSUBSCRIBE_REQUEST, new UnsubscribeRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.DISPATCH_RESPONSE, new DispatchResponseHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.GET_CLIENT_LIST_REQUEST, new GetClientListRequestHandler(this.getNettyServer().getNode()));

        messageHandler.registerHandler(MessageType.SYSTEM_INFO_REQUEST, new SystemInfoRequestHandler(this.getNettyServer().getNode()));

    }

    private static void registerCodecs(MessageEncoder messageEncoder, MessageDecoder messageDecoder) {
        MessageCodecRegistry.registerCommon(messageEncoder, messageDecoder);
        messageEncoder.registerEncoder(MessageType.ACK_REQUEST, new AckRequestEncoder());
        messageDecoder.registerDecoder(MessageType.ACK_REQUEST, new AckRequestDecoder());
        messageEncoder.registerEncoder(MessageType.ACK_RESPONSE, new AckResponseEncoder());
        messageDecoder.registerDecoder(MessageType.ACK_RESPONSE, new AckResponseDecoder());
    }
}
