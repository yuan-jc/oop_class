package ripple.common.tcp;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import io.netty.handler.codec.LengthFieldPrepender;
import org.junit.Test;
import ripple.common.tcp.message.DispatchResponse;
import ripple.common.tcp.message.GetClientListRequest;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncResponse;

import java.util.UUID;

import static org.junit.Assert.*;

public class MessageCodecRegistryTest {
    @Test
    public void dispatchResponseDoesNotUseRequestDecoder() {
        for (boolean packed : new boolean[] { false, true }) {
            DispatchResponse response = new DispatchResponse();
            response.setUuid(UUID.randomUUID());
            response.setSuccess(true);
            Message read = roundTrip(packed, response);
            assertEquals(DispatchResponse.class, read.getClass());
            assertEquals(response.getUuid(), read.getUuid());
            assertTrue(((DispatchResponse) read).isSuccess());
        }
    }

    @Test
    public void clientListRequestDoesNotUseResponseDecoder() {
        for (boolean packed : new boolean[] { false, true }) {
            GetClientListRequest request = new GetClientListRequest();
            request.setUuid(UUID.randomUUID());
            request.setClientListSignature("signature-123");
            Message read = roundTrip(packed, request);
            assertEquals(GetClientListRequest.class, read.getClass());
            assertEquals(request.getUuid(), read.getUuid());
            assertEquals(request.getClientListSignature(), ((GetClientListRequest) read).getClientListSignature());
        }
    }

    @Test
    public void syncResultsKeepOldCodesAndRoundTripNewFailure() {
        assertEquals(0, Result.SUCCESS.getValue());
        assertEquals(1, Result.DUPLICATED.getValue());
        assertEquals(2, Result.STORAGE_FAILURE.getValue());
        for (boolean packed : new boolean[] { false, true }) {
            for (Result result : Result.values()) {
                SyncResponse response = new SyncResponse();
                response.setUuid(UUID.randomUUID());
                response.setResult(result);
                SyncResponse read = (SyncResponse) roundTrip(packed, response);
                assertEquals(response.getUuid(), read.getUuid());
                assertSame(result, read.getResult());
            }
        }
    }

    private static Message roundTrip(boolean packed, Message message) {
        MessageEncoder encoder = new MessageEncoder(packed);
        MessageDecoder decoder = new MessageDecoder(packed);
        MessageCodecRegistry.registerCommon(encoder, decoder);
        EmbeddedChannel sender = packed ? new EmbeddedChannel(encoder)
                : new EmbeddedChannel(new LengthFieldPrepender(4), encoder);
        EmbeddedChannel receiver = packed ? new EmbeddedChannel(new PackedFrameDecoder(), decoder)
                : new EmbeddedChannel(new LengthFieldBasedFrameDecoder(PackedFrame.MAX_FRAME_BYTES, 0, 4, 0, 4), decoder);
        try {
            assertTrue(sender.writeOutbound(message));
            Object frame;
            while ((frame = sender.readOutbound()) != null) {
                receiver.writeInbound(frame);
            }
            Message received = receiver.readInbound();
            assertNotNull(received);
            assertNull(receiver.readInbound());
            return received;
        } finally {
            sender.finishAndReleaseAll();
            receiver.finishAndReleaseAll();
        }
    }
}
