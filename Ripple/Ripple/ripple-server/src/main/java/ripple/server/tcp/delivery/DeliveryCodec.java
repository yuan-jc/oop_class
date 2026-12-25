package ripple.server.tcp.delivery;

import io.netty.buffer.ByteBuf;
import ripple.common.tcp.*;
import ripple.common.tcp.encoder.SyncRequestEncoder;
import ripple.common.tcp.decoder.SyncRequestDecoder;
import ripple.common.tcp.message.SyncRequest;
import java.util.UUID;

public final class DeliveryCodec implements Encoder, Decoder {
    private final DeliveryProtocols protocols;
    public DeliveryCodec() { this(DeliveryProtocols.defaults()); }
    public DeliveryCodec(DeliveryProtocols protocols) { this.protocols = protocols; }
    public static void register(MessageEncoder encoder, MessageDecoder decoder) {
        DeliveryCodec codec = new DeliveryCodec();
        encoder.registerEncoder(MessageType.DELIVERY_REQUEST, codec);
        decoder.registerDecoder(MessageType.DELIVERY_REQUEST, codec);
    }
    @Override public void encode(Message message, ByteBuf buf) {
        DeliveryRequest request = (DeliveryRequest) message;
        DeliveryProtocolFactory protocol = protocols.byId(request.protocolId);
        if (!protocol.mode().equals(request.mode)) throw new IllegalArgumentException("Mismatched delivery name and ID");
        buf.writeByte(MessageType.DELIVERY_REQUEST.getValue());
        buf.writeByte(protocol.wireId());
        buf.writeLong(request.session.getMostSignificantBits()).writeLong(request.session.getLeastSignificantBits());
        buf.writeLong(request.sequence);
        new SyncRequestEncoder().encodeBody(request, buf, false);
        buf.writeInt(request.getFromId());
    }
    @Override public Message decode(ByteBuf buf, MessageType type) {
        int protocolId = buf.readUnsignedByte();
        protocols.byId(protocolId); // reject unknown IDs before decoding or applying payload
        UUID session = new UUID(buf.readLong(), buf.readLong());
        long sequence = buf.readLong();
        SyncRequest request = new SyncRequestDecoder().decodeBody(buf, false);
        request.setFromId(buf.readInt());
        if (buf.isReadable()) throw new IllegalArgumentException("Trailing delivery bytes");
        return new DeliveryRequest(request, protocolId, session, sequence, protocols);
    }
}
