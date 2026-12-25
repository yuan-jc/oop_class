package ripple.server.tcp.delivery;
public final class KeyOrderedDeliveryProtocolFactory extends DeliveryProtocolFactory {
    @Override public String mode() { return "key-ordered"; }
    @Override public int wireId() { return 2; }
    @Override public DeliverySender createSender(java.util.concurrent.Executor executor) {
        return new SequencedDeliverySender(this, new KeyDeliveryStream(), createConfirmation(), executor);
    }
    @Override public DeliveryReceiver createReceiver() {
        return new SequencedDeliveryReceiver(wireId(), new KeyDeliveryStream(), createConfirmation());
    }
}
