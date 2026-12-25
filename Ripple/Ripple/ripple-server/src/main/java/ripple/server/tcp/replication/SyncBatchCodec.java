package ripple.server.tcp.replication;

import io.netty.buffer.ByteBuf;
import ripple.common.entity.Constants;
import ripple.common.tcp.Decoder;
import ripple.common.tcp.Encoder;
import ripple.common.tcp.Message;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.decoder.SyncRequestDecoder;
import ripple.common.tcp.encoder.SyncRequestEncoder;
import ripple.common.tcp.message.SyncRequest;

import java.util.ArrayList;
import java.util.List;

/** One type/frame header, count and fromId; ordinary request fields per entry. */
final class SyncBatchCodec implements Encoder, Decoder {
    static final int MAX_COUNT = 64;
    static final int MAX_BODY = 16 * 1024;
    static final int HEADER_BODY = 5; // u8 count + int fromId (excluding type/frame header)
    static final int MAX_ENTRY = 512; // individual compression starts at a 512-byte value
    private final SyncRequestEncoder encoder = new SyncRequestEncoder();
    private final SyncRequestDecoder decoder = new SyncRequestDecoder();

    @Override public void encode(Message message, ByteBuf buf) {
        List<SyncRequest> entries = ((SyncBatch) message).entries;
        checkCount(entries.size());
        int fromId = entries.get(0).getFromId();
        buf.writeByte(MessageType.SYNC_BATCH_REQUEST.getValue());
        int start = buf.writerIndex();
        buf.writeByte(entries.size()).writeInt(fromId);
        for (SyncRequest entry : entries) {
            if (entry.getFromId() != fromId) throw new IllegalArgumentException("Mixed batch senders");
            checkOperation(entry);
            int entryStart = buf.writerIndex();
            encoder.encodeBody(entry, buf, false);
            checkEntry(buf.writerIndex() - entryStart);
        }
        checkBody(buf.writerIndex() - start);
    }

    @Override public Message decode(ByteBuf buf, MessageType type) {
        checkBody(buf.readableBytes());
        int count = buf.readUnsignedByte();
        checkCount(count);
        int fromId = buf.readInt();
        List<SyncRequest> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int start = buf.readerIndex();
            SyncRequest entry = decoder.decodeBody(buf, false);
            checkEntry(buf.readerIndex() - start);
            checkOperation(entry);
            entry.setFromId(fromId);
            entries.add(entry);
        }
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing SYNC batch data");
        return new SyncBatch(entries);
    }

    private static void checkEntry(int bytes) {
        if (bytes > MAX_ENTRY) throw new IllegalArgumentException("Oversize SYNC batch entry: " + bytes);
    }

    private static void checkOperation(SyncRequest request) {
        String operation = request.getOperationType();
        if (!Constants.MESSAGE_TYPE_UPDATE.equals(operation) && !Constants.MESSAGE_TYPE_DELETE.equals(operation)
                && !Constants.MESSAGE_TYPE_INCREMENTAL_UPDATE.equals(operation)) {
            throw new IllegalArgumentException("Invalid SYNC batch operation: " + operation);
        }
    }

    private static void checkCount(int count) {
        if (count < 2 || count > MAX_COUNT) throw new IllegalArgumentException("Invalid SYNC batch count: " + count);
    }

    private static void checkBody(int bytes) {
        if (bytes < HEADER_BODY || bytes > MAX_BODY) throw new IllegalArgumentException("Invalid SYNC batch body: " + bytes);
    }
}
