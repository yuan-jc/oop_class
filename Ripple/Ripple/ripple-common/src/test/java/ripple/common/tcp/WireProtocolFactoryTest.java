package ripple.common.tcp;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import ripple.common.entity.Constants;
import ripple.common.tcp.message.PutRequest;
import ripple.common.tcp.message.SyncRequest;

import java.util.Collections;
import java.util.Date;
import java.util.UUID;

import static org.junit.Assert.*;

public class WireProtocolFactoryTest {
    private static final String PACKED = "ripple.wire.packedFrame";
    private static final String COMPRESS = "ripple.wire.frameCompression";
    private static final String COMPACT = "ripple.wire.compact";
    private static final UUID ID = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private final String[] keys = {PACKED, COMPRESS, COMPACT};
    private final String[] previous = new String[keys.length];

    @Before public void save() {
        for (int i = 0; i < keys.length; i++) previous[i] = System.getProperty(keys[i]);
        System.setProperty(COMPACT, "true");
        System.setProperty(COMPRESS, "false");
    }

    @After public void restore() {
        for (int i = 0; i < keys.length; i++) {
            if (previous[i] == null) System.clearProperty(keys[i]);
            else System.setProperty(keys[i], previous[i]);
        }
    }

    private static ByteBuf wire(EmbeddedChannel sender, Message message) {
        assertTrue(sender.writeOutbound(message));
        ByteBuf bytes = Unpooled.buffer();
        ByteBuf part;
        while ((part = sender.readOutbound()) != null) {
            try { bytes.writeBytes(part); } finally { part.release(); }
        }
        return bytes;
    }

    @Test public void putWireDemo() {
        String fields = "000000036c6162000000057468656d65000000046461726b";
        String binaryId = "00112233445566778899aabbccddeeff";
        String textId = "0000002430303131323233332d343435352d363637372d383839392d616162626363646465656666";
        for (boolean packed : new boolean[]{false, true}) {
            System.setProperty(PACKED, Boolean.toString(packed));
            WireProtocolFactory family = WireProtocolFactory.configured();
            EmbeddedChannel sender = new EmbeddedChannel();
            EmbeddedChannel receiver = new EmbeddedChannel();
            try {
                family.install(sender.pipeline(), MessageCodecRegistry::registerCommon);
                family.install(receiver.pipeline(), MessageCodecRegistry::registerCommon);
                PutRequest request = new PutRequest();
                request.setUuid(ID);
                request.setApplicationName("lab");
                request.setKey("theme");
                request.setValue("dark");
                ByteBuf frame = wire(sender, request);
                String hex;
                int length;
                try {
                    hex = ByteBufUtil.hexDump(frame);
                    length = frame.readableBytes();
                    assertEquals((packed ? "00a00028" + binaryId : "000000410a" + textId) + fields, hex);
                    assertTrue(receiver.writeInbound(frame.retainedDuplicate()));
                } finally { frame.release(); }
                PutRequest decoded = receiver.readInbound();
                assertEquals(ID, decoded.getUuid());
                assertEquals("lab", decoded.getApplicationName());
                assertEquals("theme", decoded.getKey());
                assertEquals("dark", decoded.getValue());
                assertNull(receiver.readInbound());
                System.out.printf("WIRE %s bytes=%d hex=%s decoded=%s/%s=%s%n", packed ? "Packed" : "v0",
                        length, hex, decoded.getApplicationName(), decoded.getKey(), decoded.getValue());
            } finally {
                sender.finishAndReleaseAll();
                receiver.finishAndReleaseAll();
            }
        }
    }

    @Test public void compressionSettingBelongsToTheSelectedFamily() {
        System.setProperty(PACKED, "true");
        System.setProperty(COMPRESS, "true");
        WireProtocolFactory family = WireProtocolFactory.configured();
        System.setProperty(COMPRESS, "false");
        System.clearProperty(PACKED);
        EmbeddedChannel sender = new EmbeddedChannel();
        EmbeddedChannel receiver = new EmbeddedChannel();
        try {
            family.install(sender.pipeline(), MessageCodecRegistry::registerCommon);
            family.install(receiver.pipeline(), MessageCodecRegistry::registerCommon);
            SyncRequest sync = new SyncRequest();
            sync.setUuid(ID);
            sync.setMessageUuid(ID);
            sync.setOperationType(Constants.MESSAGE_TYPE_UPDATE);
            sync.setApplicationName("lab");
            sync.setKey("theme");
            sync.setValue(String.join("", Collections.nCopies(2048, "x")));
            sync.setLastUpdate(new Date(0));
            ByteBuf frame = wire(sender, sync);
            try {
                assertTrue((frame.getInt(0) & PackedFrame.COMPRESSED_MASK) != 0);
                assertTrue(receiver.writeInbound(frame.retainedDuplicate()));
            } finally { frame.release(); }
            assertEquals(sync.getValue(), ((SyncRequest) receiver.readInbound()).getValue());
        } finally {
            sender.finishAndReleaseAll();
            receiver.finishAndReleaseAll();
        }
    }
}
