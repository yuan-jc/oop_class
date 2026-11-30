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

import ripple.common.config.RippleConfig;

import io.netty.channel.ChannelPipeline;
import java.util.function.BiConsumer;

/** Creates matching framing and message codecs for one connection. */
public abstract class WireProtocolFactory {
    public static WireProtocolFactory configured() {
        return forMode(RippleConfig.enabled("ripple.wire.packedFrame"));
    }

    static WireProtocolFactory forMode(boolean packed) {
        return packed ? new PackedProtocolFactory(PackedFrame.compressionEnabled())
                : new LegacyProtocolFactory();
    }

    abstract void installFraming(ChannelPipeline pipeline);
    abstract MessageEncoder createEncoder();
    abstract MessageDecoder createDecoder();

    public final void install(ChannelPipeline pipeline, BiConsumer<MessageEncoder, MessageDecoder> register) {
        MessageEncoder encoder = createEncoder();
        MessageDecoder decoder = createDecoder();
        register.accept(encoder, decoder);
        installFraming(pipeline);
        pipeline.addLast(encoder, decoder);
    }
}
