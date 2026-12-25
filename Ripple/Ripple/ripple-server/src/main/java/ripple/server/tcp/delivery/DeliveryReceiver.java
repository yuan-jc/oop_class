package ripple.server.tcp.delivery;

import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import java.util.function.Supplier;

public abstract class DeliveryReceiver {
    private final int protocolId;
    protected DeliveryReceiver(int protocolId) { this.protocolId = protocolId; }
    protected final DeliveryRequest envelope(SyncRequest request) {
        if (!(request instanceof DeliveryRequest)) throw new IllegalArgumentException("Missing delivery envelope");
        DeliveryRequest delivery = (DeliveryRequest) request;
        if (delivery.protocolId != protocolId) throw new IllegalArgumentException("Mismatched delivery receiver");
        return delivery;
    }
    public abstract Result receive(SyncRequest request, Supplier<Result> apply);
}
