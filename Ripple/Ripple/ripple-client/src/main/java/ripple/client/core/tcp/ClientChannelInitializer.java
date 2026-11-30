// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.client.core.tcp;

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
import ripple.common.tcp.MessageCodecRegistry;
import ripple.common.tcp.WireProtocolFactory;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.handler.HeartbeatRequestHandler;

/**
 * @author Zhen Tang
 */
public class ClientChannelInitializer extends ChannelInitializer<SocketChannel> {
    private RippleClient rippleClient;

    private RippleClient getRippleClient() {
        return rippleClient;
    }

    private void setRippleClient(RippleClient rippleClient) {
        this.rippleClient = rippleClient;
    }

    public ClientChannelInitializer(RippleClient rippleClient) {
        this.setRippleClient(rippleClient);
    }

    @Override
    protected void initChannel(SocketChannel socketChannel) {
        ChannelPipeline pipeline = socketChannel.pipeline();
        MessageHandler messageHandler = new ClientMessageHandler();
        WireProtocolFactory.configured().install(pipeline, MessageCodecRegistry::registerCommon);
        pipeline.addLast(messageHandler);

        messageHandler.registerHandler(MessageType.HEARTBEAT_REQUEST, new HeartbeatRequestHandler());

        messageHandler.registerHandler(MessageType.SYNC_REQUEST, new SyncRequestHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.SYNC_RESPONSE, new SyncResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.GET_RESPONSE, new GetResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.PUT_RESPONSE, new PutResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.DELETE_RESPONSE, new DeleteResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.INCREMENTAL_UPDATE_RESPONSE, new IncrementalUpdateResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.SUBSCRIBE_RESPONSE, new SubscribeResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.UNSUBSCRIBE_RESPONSE, new UnsubscribeResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.DISPATCH_REQUEST, new DispatchRequestHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.GET_CLIENT_LIST_RESPONSE, new GetClientListResponseHandler(this.getRippleClient()));

        messageHandler.registerHandler(MessageType.SYSTEM_INFO_RESPONSE, new SystemInfoResponseHandler(this.getRippleClient()));
    }
}
