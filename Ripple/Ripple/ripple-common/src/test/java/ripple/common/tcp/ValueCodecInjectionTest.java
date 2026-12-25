package ripple.common.tcp;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.Test;
import ripple.common.entity.Constants;
import ripple.common.tcp.decoder.SyncRequestDecoder;
import ripple.common.tcp.encoder.SyncRequestEncoder;
import ripple.common.tcp.message.SyncRequest;

import java.util.Collections;
import java.util.Date;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ValueCodecInjectionTest {
    @Test
    public void syncCodecsUseInjectedValueCodec() {
        final DeflateValueCodec deflate = new DeflateValueCodec();
        final boolean[] written = {false};
        final boolean[] read = {false};
        ValueCodec spy = new ValueCodec() {
            @Override
            public boolean write(String value, ByteBuf buffer, boolean allowCompression) {
                written[0] = true;
                return deflate.write(value, buffer, allowCompression);
            }

            @Override
            public String readCompressed(ByteBuf buffer) {
                read[0] = true;
                return deflate.readCompressed(buffer);
            }
        };

        SyncRequest request = new SyncRequest();
        request.setUuid(UUID.randomUUID());
        request.setMessageUuid(UUID.randomUUID());
        request.setOperationType(Constants.MESSAGE_TYPE_UPDATE);
        request.setApplicationName("lab");
        request.setKey("theme");
        request.setValue(String.join("", Collections.nCopies(700, "x")));
        request.setLastUpdate(new Date(0));
        request.setLastUpdateServerId(1);

        ByteBuf buffer = Unpooled.buffer();
        try {
            boolean compressed = new SyncRequestEncoder(spy).encodeBody(request, buffer, true);
            assertTrue(compressed);
            assertTrue(written[0]);

            SyncRequest decoded = new SyncRequestDecoder(spy).decodeBody(buffer, compressed);
            assertTrue(read[0]);
            assertEquals(request.getValue(), decoded.getValue());
        } finally {
            buffer.release();
        }
    }
}
