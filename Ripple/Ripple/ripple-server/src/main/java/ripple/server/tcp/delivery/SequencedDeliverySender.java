package ripple.server.tcp.delivery;

import ripple.common.tcp.message.SyncRequest;
import java.util.UUID;
import java.util.concurrent.Executor;

final class SequencedDeliverySender extends DeliverySender {
    private final DeliveryStream streams;
    SequencedDeliverySender(DeliveryProtocolFactory protocol, DeliveryStream streams, DeliveryConfirmation confirmation, Executor executor) {
        super(protocol, confirmation, executor); this.streams = streams;
    }
    @Override protected String laneKey(SyncRequest request) { return streams.key(request); }
    @Override protected SyncRequest prepare(SyncRequest request, Lane lane, boolean direct) {
        return new DeliveryRequest(request, protocol, session, ++lane.sequence);
    }
    @Override protected boolean maySend(Entry entry) { return entry.lane.entries.peek() == entry; }
    @Override public boolean requiresDirectDelivery() { return true; }
    @Override public synchronized void retryTracked(UUID message, Runnable resubmit, Runnable missingSequence) {
        if (!contains(message)) missingSequence.run();
        pump();
    }
}
