package ripple.server.tcp.replication;

/**
 * Strategy object that decides the batching limits for one replication
 * connection. The default implementation preserves the protocol limits in
 * {@link SyncBatchCodec}; alternative policies can trade latency against
 * aggregation size without changing {@link BatchReplicationSender}.
 * Values larger than the receiver-side protocol limits are not negotiated and
 * should not be used; the codec remains the final guard for the wire format.
 */
public interface BatchPolicy {
    int maxCount();

    int maxBodyBytes();

    int maxEntryBytes();

    long maxWaitMillis();
}
