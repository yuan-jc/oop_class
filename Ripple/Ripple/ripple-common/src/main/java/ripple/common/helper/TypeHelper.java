// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.common.helper;

import ripple.common.config.RippleConfig;

import io.netty.buffer.ByteBuf;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * @author Zhen Tang
 */
public final class TypeHelper {
    private static final ThreadLocal<Boolean> V0_BODY = new ThreadLocal<>();

    /** Applies only while a synchronous message codec is reading or writing this frame. */
    public static <T> T withV0Body(Supplier<T> action) {
        Boolean previous = V0_BODY.get();
        V0_BODY.set(true);
        try {
            return action.get();
        } finally {
            if (previous == null) V0_BODY.remove();
            else V0_BODY.set(previous);
        }
    }

    private TypeHelper() {

    }

    public static UUID readUuid(ByteBuf byteBuf) {
        if (isCompactWire()) {
            return new UUID(byteBuf.readLong(), byteBuf.readLong());
        }
        return UUID.fromString(TypeHelper.readString(byteBuf));
    }

    public static void writeUuid(UUID value, ByteBuf byteBuf) {
        if (isCompactWire()) {
            byteBuf.writeLong(value.getMostSignificantBits());
            byteBuf.writeLong(value.getLeastSignificantBits());
            return;
        }
        TypeHelper.writeString(value.toString(), byteBuf);
    }

    /** 通信双方必须使用相同配置，协议不自动探测格式。 */
    public static boolean isCompactWire() {
        return !Boolean.TRUE.equals(V0_BODY.get()) && RippleConfig.enabled("ripple.wire.compact");
    }

    public static String readString(ByteBuf byteBuf) {
        int size = byteBuf.readInt();
        if (size < 0 || size > byteBuf.readableBytes()) {
            throw new IllegalArgumentException("Invalid string length: " + size);
        }
        byte[] bytes = new byte[size];
        byteBuf.readBytes(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static void writeString(String value, ByteBuf byteBuf) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        byteBuf.writeInt(bytes.length);
        byteBuf.writeBytes(bytes);
    }

    public static boolean readBoolean(ByteBuf byteBuf) {
        byte value = byteBuf.readByte();
        return value == 1 ? true : false;
    }

    public static void writeBoolean(boolean value, ByteBuf byteBuf) {
        byteBuf.writeByte(value ? (byte) 1 : (byte) 0);
    }
}
