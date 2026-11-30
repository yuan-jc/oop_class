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

final class PackedProtocolFactory extends WireProtocolFactory {
    private final boolean allowCompression;

    PackedProtocolFactory(boolean allowCompression) {
        this.allowCompression = allowCompression;
    }

    @Override
    void installFraming(ChannelPipeline pipeline) {
        pipeline.addLast(new PackedFrameDecoder());
    }

    @Override
    MessageEncoder createEncoder() {
        return new MessageEncoder(true, allowCompression);
    }

    @Override
    MessageDecoder createDecoder() {
        return new MessageDecoder(true, allowCompression);
    }
}
