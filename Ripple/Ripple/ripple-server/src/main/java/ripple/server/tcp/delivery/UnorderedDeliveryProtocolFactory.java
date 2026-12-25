package ripple.server.tcp.delivery;
public final class UnorderedDeliveryProtocolFactory extends DeliveryProtocolFactory {
    @Override public String mode() { return "unordered"; }
    @Override public int wireId() { return 0; }
    @Override public DeliverySender createSender(java.util.concurrent.Executor executor) {
        return new UnorderedDeliverySender(this, createConfirmation(), executor);
    }
    @Override public DeliveryReceiver createReceiver() { return new UnorderedDeliveryReceiver(wireId()); }
}
