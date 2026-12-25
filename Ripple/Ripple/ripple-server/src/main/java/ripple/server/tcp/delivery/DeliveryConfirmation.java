package ripple.server.tcp.delivery;

import ripple.common.tcp.message.Result;

/** Only application persistence or an already persisted duplicate confirms delivery. */
public final class DeliveryConfirmation {
    public boolean accepted(Result result) {
        return result == Result.SUCCESS || result == Result.DUPLICATED;
    }
}
