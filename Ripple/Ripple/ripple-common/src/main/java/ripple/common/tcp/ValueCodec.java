package ripple.common.tcp;

import io.netty.buffer.ByteBuf;

/**
 * Strategy for encoding and decoding the value field of a message.
 * A codec may choose to compress the value; the return value of
 * {@link #write(String, ByteBuf, boolean)} tells the frame encoder whether
 * the compressed-value bit must be set.
 */
public interface ValueCodec {
    boolean write(String value, ByteBuf buffer, boolean allowCompression);

    String readCompressed(ByteBuf buffer);
}
