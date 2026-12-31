package ripple.common.delivery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.*;

/** Disk queue survives channel changes. No network operation runs inside a SQL transaction. */
public final class DeliveryPump implements AutoCloseable {
    @FunctionalInterface public interface Transport {
        void send(SqliteJournal.Task task);
    }

    private static final Logger LOG = LoggerFactory.getLogger(DeliveryPump.class);
    private final SqliteJournal journal;
    private final Transport transport;
    private final RetryPolicy policy;
    private ScheduledExecutorService worker;

    public DeliveryPump(SqliteJournal journal, Transport transport, RetryPolicy policy) {
        this.journal = journal;
        this.transport = transport;
        this.policy = policy;
    }

    public synchronized void start() {
        if (worker != null) return;
        worker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread t = new Thread(task, "ripple-outbox");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(() -> {
            try { poll(System.currentTimeMillis()); }
            catch (RuntimeException e) { LOG.error("Outbox poll failed", e); }
        }, 0, 50, TimeUnit.MILLISECONDS);
    }

    public void poll(long now) {
        for (SqliteJournal.Task task : journal.claim(now, policy)) {
            try { transport.send(task); }
            catch (RuntimeException e) { LOG.warn("Delivery {} remains pending", task.ticket, e); }
        }
    }

    /** Called only after the remote application reports acceptance. Late ACKs are harmless. */
    public synchronized void confirmed(UUID ticket) {
        if (worker != null) worker.execute(() -> {
            try { journal.confirm(ticket); }
            catch (RuntimeException e) { LOG.warn("ACK not saved, will retry {}", ticket, e); }
        });
    }

    @Override public synchronized void close() {
        if (worker != null) worker.shutdown();
        worker = null;
    }
}
