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

import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;

final class LegacyProtocolFactory extends WireProtocolFactory {
    @Override
    void installFraming(ChannelPipeline pipeline) {
        int width = PackedFrame.HEADER_BYTES;
        pipeline.addLast(new LengthFieldBasedFrameDecoder(PackedFrame.MAX_FRAME_BYTES, 0, width, 0, width));
        pipeline.addLast(new LengthFieldPrepender(width));
    }

    @Override
    MessageEncoder createEncoder() {
        return new MessageEncoder(false, false);
    }

    @Override
    MessageDecoder createDecoder() {
        return new MessageDecoder(false, false);
    }
}
