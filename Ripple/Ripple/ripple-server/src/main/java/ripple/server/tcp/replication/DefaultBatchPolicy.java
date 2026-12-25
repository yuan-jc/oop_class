package ripple.server.tcp.replication;

/** Default batching policy: 2..64 entries, at most 16 KiB body and a 10 ms wait. */
public final class DefaultBatchPolicy implements BatchPolicy {
    public static final int DEFAULT_MAX_WAIT_MILLIS = 10;

    @Override
    public int maxCount() {
        return SyncBatchCodec.MAX_COUNT;
    }

    @Override
    public int maxBodyBytes() {
        return SyncBatchCodec.MAX_BODY;
    }

    @Override
    public int maxEntryBytes() {
        return SyncBatchCodec.MAX_ENTRY;
    }

    @Override
    public long maxWaitMillis() {
        return DEFAULT_MAX_WAIT_MILLIS;
    }
}
