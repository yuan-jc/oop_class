package ripple.server.tcp.delivery;

import ripple.common.tcp.message.SyncRequest;

/** Shared by both products of a sequenced family, so their stream boundaries agree. */
interface DeliveryStream {
    String key(SyncRequest request);
}

final class TargetDeliveryStream implements DeliveryStream {
    @Override public String key(SyncRequest request) { return ""; }
}

final class KeyDeliveryStream implements DeliveryStream {
    @Override public String key(SyncRequest request) {
        return request.getApplicationName().length() + ":" + request.getApplicationName() + request.getKey();
    }
}
