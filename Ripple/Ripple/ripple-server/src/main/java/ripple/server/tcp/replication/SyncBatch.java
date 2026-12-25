package ripple.server.tcp.replication;

import ripple.common.tcp.Message;
import ripple.common.tcp.MessageType;
import ripple.common.tcp.message.SyncRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class SyncBatch extends Message {
    final List<SyncRequest> entries;

    SyncBatch(List<SyncRequest> entries) {
        setType(MessageType.SYNC_BATCH_REQUEST);
        this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
    }
}
