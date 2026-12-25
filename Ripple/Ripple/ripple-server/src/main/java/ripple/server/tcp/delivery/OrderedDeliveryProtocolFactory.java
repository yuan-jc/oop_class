package ripple.server.tcp.delivery;
public final class OrderedDeliveryProtocolFactory extends DeliveryProtocolFactory {
    @Override public String mode() { return "ordered"; }
    @Override public int wireId() { return 1; }
    @Override public DeliverySender createSender(java.util.concurrent.Executor executor) {
        return new SequencedDeliverySender(this, new TargetDeliveryStream(), createConfirmation(), executor);
    }
    @Override public DeliveryReceiver createReceiver() {
        return new SequencedDeliveryReceiver(wireId(), new TargetDeliveryStream(), createConfirmation());
    }
}
