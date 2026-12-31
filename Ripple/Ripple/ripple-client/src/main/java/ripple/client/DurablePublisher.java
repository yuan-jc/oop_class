package ripple.client;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import ripple.common.delivery.DeliveryPump;
import ripple.common.delivery.RetryPolicy;
import ripple.common.delivery.SqliteJournal;
import ripple.common.entity.ClientMetadata;
import ripple.common.helper.TypeHelper;
import ripple.common.tcp.Message;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.decoder.DeleteRequestDecoder;
import ripple.common.tcp.decoder.IncrementalUpdateRequestDecoder;
import ripple.common.tcp.decoder.PutRequestDecoder;
import ripple.common.tcp.encoder.DeleteRequestEncoder;
import ripple.common.tcp.encoder.IncrementalUpdateRequestEncoder;
import ripple.common.tcp.encoder.PutRequestEncoder;

import java.util.UUID;

/** Stable UUID and destination across reconnections, including a lost PUT response. */
final class DurablePublisher implements PublicationSender {
    private final SqliteJournal journal;
    private final DeliveryPump pump;

    DurablePublisher(SqliteJournal journal, PublicationSender delegate) {
        this.journal = journal;
        pump = new DeliveryPump(journal,
                task -> delegate.submit(task.target, decode(task.body)), RetryPolicy.exponential());
    }

    void start() { pump.start(); }
    void stop() { pump.close(); }
    void confirmed(UUID id) { pump.confirmed(id); }

    @Override public void submit(ClientMetadata target, Message request) {
        journal.publish(request.getUuid(), target, encode(request));
    }

    // Storage always uses the legacy body, independent of the connection configuration.
    static byte[] encode(Message request) {
        ByteBuf b = Unpooled.buffer();
        try {
            return TypeHelper.withV0Body(() -> {
                switch (request.getType()) {
                    case PUT_REQUEST: new PutRequestEncoder().encode(request, b); break;
                    case DELETE_REQUEST: new DeleteRequestEncoder().encode(request, b); break;
                    case INCREMENTAL_UPDATE_REQUEST: new IncrementalUpdateRequestEncoder().encode(request, b); break;
                    default: throw new IllegalArgumentException("Unsupported publication");
                }
                return ByteBufUtil.getBytes(b);
            });
        } finally { b.release(); }
    }

    static Message decode(byte[] data) {
        ByteBuf b = Unpooled.wrappedBuffer(data);
        try {
            return TypeHelper.withV0Body(() -> {
                MessageType type = MessageType.get(b.readByte());
                switch (type) {
                    case PUT_REQUEST: return new PutRequestDecoder().decode(b, type);
                    case DELETE_REQUEST: return new DeleteRequestDecoder().decode(b, type);
                    case INCREMENTAL_UPDATE_REQUEST: return new IncrementalUpdateRequestDecoder().decode(b, type);
                    default: throw new IllegalArgumentException("Invalid persisted publication");
                }
            });
        } finally { b.release(); }
    }
}
