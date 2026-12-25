package ripple.server.tcp.delivery;

import ripple.common.tcp.message.SyncRequest;
import java.util.UUID;
import java.util.concurrent.Executor;

final class UnorderedDeliverySender extends DeliverySender {
    UnorderedDeliverySender(DeliveryProtocolFactory protocol, DeliveryConfirmation confirmation, Executor executor) { super(protocol, confirmation, executor); }
    @Override protected String laneKey(SyncRequest request) { return ""; }
    @Override protected SyncRequest prepare(SyncRequest request, Lane lane, boolean direct) {
        return direct ? new DeliveryRequest(request, protocol, UUID.randomUUID(), 1) : request;
    }
    @Override protected boolean maySend(Entry entry) { return true; }
    @Override public boolean requiresDirectDelivery() { return false; }
    @Override public void retryTracked(UUID message, Runnable resubmit, Runnable missingSequence) { resubmit.run(); }
}
