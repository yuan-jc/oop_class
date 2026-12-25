package ripple.server.tcp.delivery;

import ripple.common.tcp.MessageType;
import ripple.common.tcp.message.SyncRequest;
import java.util.UUID;

/** Explicit direct-delivery envelope: old peers reject type 25 instead of silently downgrading. */
public final class DeliveryRequest extends SyncRequest {
    public final String mode;
    public final int protocolId;
    public final UUID session;
    public final long sequence;

    public DeliveryRequest(SyncRequest request, String mode, UUID session, long sequence) {
        this(request, DeliveryProtocols.defaults().named(mode).wireId(), session, sequence);
    }
    public DeliveryRequest(SyncRequest request, int protocolId, UUID session, long sequence) {
        this(request, protocolId, session, sequence, DeliveryProtocols.defaults());
    }
    public DeliveryRequest(SyncRequest request, int protocolId, UUID session, long sequence, DeliveryProtocols protocols) {
        this(request, protocols.byId(protocolId), session, sequence);
    }
    public DeliveryRequest(SyncRequest request, DeliveryProtocolFactory protocol, UUID session, long sequence) {
        this.mode = protocol.mode();
        this.protocolId = protocol.wireId();
        if (protocolId < 0 || protocolId > 255) throw new IllegalArgumentException("Invalid delivery protocol ID");
        if (sequence < 1) throw new IllegalArgumentException("Invalid delivery envelope");
        this.session = java.util.Objects.requireNonNull(session); this.sequence = sequence;
        setType(MessageType.DELIVERY_REQUEST);
        setUuid(request.getUuid()); setMessageUuid(request.getMessageUuid());
        setOperationType(request.getOperationType()); setApplicationName(request.getApplicationName());
        setKey(request.getKey()); setBaseMessageUuid(request.getBaseMessageUuid());
        setAtomicOperation(request.getAtomicOperation()); setValue(request.getValue());
        setLastUpdate(request.getLastUpdate()); setLastUpdateServerId(request.getLastUpdateServerId());
        setFromId(request.getFromId());
    }
}
