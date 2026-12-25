package ripple.server.tcp.delivery;

import ripple.common.tcp.message.*;
import java.util.function.Supplier;

final class UnorderedDeliveryReceiver extends DeliveryReceiver {
    UnorderedDeliveryReceiver(int id) { super(id); }
    @Override public Result receive(SyncRequest request, Supplier<Result> apply) {
        if (request instanceof DeliveryRequest) envelope(request);
        return apply.get();
    }
}
