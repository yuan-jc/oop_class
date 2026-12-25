package ripple.server.tcp.delivery;

import ripple.common.tcp.message.*;
import java.util.*;
import java.util.function.Supplier;

/** No gap buffering or eviction: a bounded ledger retains every admitted stream. */
final class SequencedDeliveryReceiver extends DeliveryReceiver {
    private final DeliveryStream partition;
    private final DeliveryConfirmation confirmation;
    private final Map<String, Progress> streams = new HashMap<>();
    SequencedDeliveryReceiver(int id, DeliveryStream partition, DeliveryConfirmation confirmation) {
        super(id); this.partition = partition; this.confirmation = confirmation;
    }
    @Override public synchronized Result receive(SyncRequest request, Supplier<Result> apply) {
        DeliveryRequest ordered = envelope(request);
        String key = request.getFromId() + ":" + ordered.session + ":" + partition.key(request);
        Progress progress = streams.get(key);
        if (progress == null) {
            if (streams.size() >= DeliverySender.LIMIT || ordered.sequence != 1) return Result.STORAGE_FAILURE;
            streams.put(key, progress = new Progress());
        }
        if (ordered.sequence == progress.sequence && request.getMessageUuid().equals(progress.last)) return Result.DUPLICATED;
        if (ordered.sequence != progress.sequence + 1) return Result.STORAGE_FAILURE;
        Result result = apply.get();
        if (confirmation.accepted(result)) { progress.sequence = ordered.sequence; progress.last = request.getMessageUuid(); }
        return result;
    }
    private static final class Progress { long sequence; UUID last; }
}
