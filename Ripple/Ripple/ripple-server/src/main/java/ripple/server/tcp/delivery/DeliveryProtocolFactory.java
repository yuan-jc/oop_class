package ripple.server.tcp.delivery;

/** Delivery semantics, above replication aggregation and wire framing. */
public abstract class DeliveryProtocolFactory {
    public abstract String mode();
    public abstract int wireId();
    public final DeliverySender createSender() { return createSender(Runnable::run); }
    public abstract DeliverySender createSender(java.util.concurrent.Executor executor);
    public abstract DeliveryReceiver createReceiver();
    public DeliveryConfirmation createConfirmation() { return new DeliveryConfirmation(); }

    public static DeliveryProtocolFactory select(String system, String environment, String property) {
        return DeliveryProtocols.defaults().select(system, environment, property);
    }

    public static DeliveryProtocolFactory configured(int peer) {
        return DeliveryProtocols.defaults().configured(peer);
    }
    public static DeliveryProtocolFactory configuredDefault() {
        return DeliveryProtocols.defaults().configuredDefault();
    }
}
