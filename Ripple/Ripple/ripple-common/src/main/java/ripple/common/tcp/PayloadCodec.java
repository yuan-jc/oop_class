package ripple.common.tcp;

import io.netty.buffer.ByteBuf;

/**
 * Compatibility facade for the previous static compression API.
 * New code should depend on {@link ValueCodec}; the sync request codecs use
 * {@link DeflateValueCodec} by default and accept a custom strategy through
 * their constructors.
 */
@Deprecated
public final class PayloadCodec {
    private static final ValueCodec DEFAULT = new DeflateValueCodec();

    private PayloadCodec() {
    }

    public static boolean write(String value, ByteBuf buffer, boolean allowCompression) {
        return DEFAULT.write(value, buffer, allowCompression);
    }

    public static String readCompressed(ByteBuf buffer) {
        return DEFAULT.readCompressed(buffer);
    }
}
