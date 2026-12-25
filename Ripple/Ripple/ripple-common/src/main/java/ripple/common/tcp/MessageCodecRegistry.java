// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.common.tcp;

import ripple.common.tcp.decoder.DeleteRequestDecoder;
import ripple.common.tcp.decoder.DeleteResponseDecoder;
import ripple.common.tcp.decoder.DispatchRequestDecoder;
import ripple.common.tcp.decoder.DispatchResponseDecoder;
import ripple.common.tcp.decoder.GetClientListRequestDecoder;
import ripple.common.tcp.decoder.GetClientListResponseDecoder;
import ripple.common.tcp.decoder.GetRequestDecoder;
import ripple.common.tcp.decoder.GetResponseDecoder;
import ripple.common.tcp.decoder.HeartbeatRequestDecoder;
import ripple.common.tcp.decoder.HeartbeatResponseDecoder;
import ripple.common.tcp.decoder.IncrementalUpdateRequestDecoder;
import ripple.common.tcp.decoder.IncrementalUpdateResponseDecoder;
import ripple.common.tcp.decoder.PutRequestDecoder;
import ripple.common.tcp.decoder.PutResponseDecoder;
import ripple.common.tcp.decoder.SubscribeRequestDecoder;
import ripple.common.tcp.decoder.SubscribeResponseDecoder;
import ripple.common.tcp.decoder.SyncRequestDecoder;
import ripple.common.tcp.decoder.SyncResponseDecoder;
import ripple.common.tcp.decoder.SystemInfoRequestDecoder;
import ripple.common.tcp.decoder.SystemInfoResponseDecoder;
import ripple.common.tcp.decoder.UnsubscribeRequestDecoder;
import ripple.common.tcp.decoder.UnsubscribeResponseDecoder;
import ripple.common.tcp.encoder.DeleteRequestEncoder;
import ripple.common.tcp.encoder.DeleteResponseEncoder;
import ripple.common.tcp.encoder.DispatchRequestEncoder;
import ripple.common.tcp.encoder.DispatchResponseEncoder;
import ripple.common.tcp.encoder.GetClientListRequestEncoder;
import ripple.common.tcp.encoder.GetClientListResponseEncoder;
import ripple.common.tcp.encoder.GetRequestEncoder;
import ripple.common.tcp.encoder.GetResponseEncoder;
import ripple.common.tcp.encoder.HeartbeatRequestEncoder;
import ripple.common.tcp.encoder.HeartbeatResponseEncoder;
import ripple.common.tcp.encoder.IncrementalUpdateRequestEncoder;
import ripple.common.tcp.encoder.IncrementalUpdateResponseEncoder;
import ripple.common.tcp.encoder.PutRequestEncoder;
import ripple.common.tcp.encoder.PutResponseEncoder;
import ripple.common.tcp.encoder.SubscribeRequestEncoder;
import ripple.common.tcp.encoder.SubscribeResponseEncoder;
import ripple.common.tcp.encoder.SyncRequestEncoder;
import ripple.common.tcp.encoder.SyncResponseEncoder;
import ripple.common.tcp.encoder.SystemInfoRequestEncoder;
import ripple.common.tcp.encoder.SystemInfoResponseEncoder;
import ripple.common.tcp.encoder.UnsubscribeRequestEncoder;
import ripple.common.tcp.encoder.UnsubscribeResponseEncoder;

/** The shared wire codec pairs; business handlers are registered by each role. */
public final class MessageCodecRegistry {
    private MessageCodecRegistry() {
    }

    public static void registerCommon(MessageEncoder encoder, MessageDecoder decoder) {
        registerCommon(encoder, decoder, new DeflateValueCodec());
    }

    /** Register the common codecs with an injected value-compression strategy. */
    public static void registerCommon(MessageEncoder encoder, MessageDecoder decoder, ValueCodec valueCodec) {
        register(encoder, decoder, MessageType.HEARTBEAT_REQUEST, new HeartbeatRequestEncoder(), new HeartbeatRequestDecoder());
        register(encoder, decoder, MessageType.HEARTBEAT_RESPONSE, new HeartbeatResponseEncoder(), new HeartbeatResponseDecoder());
        register(encoder, decoder, MessageType.SYNC_REQUEST, new SyncRequestEncoder(valueCodec), new SyncRequestDecoder(valueCodec));
        register(encoder, decoder, MessageType.SYNC_RESPONSE, new SyncResponseEncoder(), new SyncResponseDecoder());
        register(encoder, decoder, MessageType.GET_REQUEST, new GetRequestEncoder(), new GetRequestDecoder());
        register(encoder, decoder, MessageType.GET_RESPONSE, new GetResponseEncoder(), new GetResponseDecoder());
        register(encoder, decoder, MessageType.PUT_REQUEST, new PutRequestEncoder(), new PutRequestDecoder());
        register(encoder, decoder, MessageType.PUT_RESPONSE, new PutResponseEncoder(), new PutResponseDecoder());
        register(encoder, decoder, MessageType.DELETE_REQUEST, new DeleteRequestEncoder(), new DeleteRequestDecoder());
        register(encoder, decoder, MessageType.DELETE_RESPONSE, new DeleteResponseEncoder(), new DeleteResponseDecoder());
        register(encoder, decoder, MessageType.INCREMENTAL_UPDATE_REQUEST, new IncrementalUpdateRequestEncoder(), new IncrementalUpdateRequestDecoder());
        register(encoder, decoder, MessageType.INCREMENTAL_UPDATE_RESPONSE, new IncrementalUpdateResponseEncoder(), new IncrementalUpdateResponseDecoder());
        register(encoder, decoder, MessageType.SUBSCRIBE_REQUEST, new SubscribeRequestEncoder(), new SubscribeRequestDecoder());
        register(encoder, decoder, MessageType.SUBSCRIBE_RESPONSE, new SubscribeResponseEncoder(), new SubscribeResponseDecoder());
        register(encoder, decoder, MessageType.UNSUBSCRIBE_REQUEST, new UnsubscribeRequestEncoder(), new UnsubscribeRequestDecoder());
        register(encoder, decoder, MessageType.UNSUBSCRIBE_RESPONSE, new UnsubscribeResponseEncoder(), new UnsubscribeResponseDecoder());
        register(encoder, decoder, MessageType.DISPATCH_REQUEST, new DispatchRequestEncoder(), new DispatchRequestDecoder());
        register(encoder, decoder, MessageType.DISPATCH_RESPONSE, new DispatchResponseEncoder(), new DispatchResponseDecoder());
        register(encoder, decoder, MessageType.GET_CLIENT_LIST_REQUEST, new GetClientListRequestEncoder(), new GetClientListRequestDecoder());
        register(encoder, decoder, MessageType.GET_CLIENT_LIST_RESPONSE, new GetClientListResponseEncoder(), new GetClientListResponseDecoder());
        register(encoder, decoder, MessageType.SYSTEM_INFO_REQUEST, new SystemInfoRequestEncoder(), new SystemInfoRequestDecoder());
        register(encoder, decoder, MessageType.SYSTEM_INFO_RESPONSE, new SystemInfoResponseEncoder(), new SystemInfoResponseDecoder());
    }

    private static void register(MessageEncoder encoder, MessageDecoder decoder,
                                 MessageType type, Encoder writer, Decoder reader) {
        encoder.registerEncoder(type, writer);
        decoder.registerDecoder(type, reader);
    }
}
