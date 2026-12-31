package ripple.common.delivery;

import ripple.common.config.RippleConfig;
import ripple.common.entity.AbstractMessage;
import ripple.common.entity.ClientMetadata;
import ripple.common.storage.MessagePersistence;
import ripple.common.storage.Storage;
import ripple.common.storage.sqlite.SqliteStorage;
import ripple.common.tcp.message.Result;

import java.sql.*;
import java.util.*;

/**
 * One private JDBC connection per journal. Only this class uses its transaction,
 * so a concurrent UI read or recycle on the public connection cannot commit it.
 * A ticket identifies one destination; mid identifies one logical update.
 */
public final class SqliteJournal implements AutoCloseable {
    private final SqliteStorage writer;
    private final Connection db;
    private final int limit;

    public static SqliteJournal configured(Storage storage) {
        if (!RippleConfig.enabled("ripple.delivery.durable")) return null;
        if (!(storage instanceof SqliteStorage))
            throw new IllegalArgumentException("Durable delivery requires file-backed SQLite");
        return ((SqliteStorage) storage).journal();
    }

    public SqliteJournal(String file) {
        this(file, Integer.parseInt(RippleConfig.get("ripple.delivery.maxPending", "100000")));
    }

    SqliteJournal(String file, int limit) {
        if (limit < 1) throw new IllegalArgumentException("ripple.delivery.maxPending must be positive");
        this.limit = limit;
        if (file == null || file.trim().isEmpty() || file.contains(":memory:") || file.contains("mode=memory"))
            throw new IllegalArgumentException("Durable delivery needs a persistent SQLite file");
        writer = new SqliteStorage(file, 3);
        db = Objects.requireNonNull(writer.getConnection(), "Cannot open delivery database");
        try (Statement s = db.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS delivery_seen(mid TEXT PRIMARY KEY NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS delivery_outbox(" +
                    "ticket TEXT PRIMARY KEY NOT NULL,mid TEXT NOT NULL,host TEXT NOT NULL,port INTEGER NOT NULL," +
                    "body BLOB,due INTEGER NOT NULL DEFAULT 0,attempts INTEGER NOT NULL DEFAULT 0," +
                    "UNIQUE(mid,host,port))");
            s.execute("CREATE INDEX IF NOT EXISTS delivery_due ON delivery_outbox(due)");
            s.execute("CREATE TABLE IF NOT EXISTS delivery_subscription(" +
                    "app TEXT NOT NULL,k TEXT NOT NULL,host TEXT NOT NULL,port INTEGER NOT NULL," +
                    "PRIMARY KEY(app,k,host,port))");
            // Old versions can be recycled only after ALL target tickets are gone.
            s.execute("CREATE TRIGGER IF NOT EXISTS delivery_pin BEFORE DELETE ON message " +
                    "WHEN EXISTS(SELECT 1 FROM delivery_outbox WHERE mid=OLD.uuid AND body IS NULL) " +
                    "BEGIN SELECT RAISE(IGNORE); END");
        } catch (SQLException e) {
            close();
            throw new IllegalStateException("Cannot initialize durable delivery", e);
        }
    }

    @FunctionalInterface private interface Transaction<T> { T run() throws SQLException; }

    private <T> T transaction(Transaction<T> work) {
        try {
            db.setAutoCommit(false);
            try {
                T result = work.run();
                db.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                db.rollback();
                throw e;
            } finally {
                db.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Delivery transaction failed", e);
        }
    }

    private int update(String sql, Object... values) throws SQLException {
        try (PreparedStatement p = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) p.setObject(i + 1, values[i]);
            return p.executeUpdate();
        }
    }

    private void reserve(int added) throws SQLException {
        if (added == 0) return;
        try (Statement s = db.createStatement();
             ResultSet rows = s.executeQuery("SELECT count(*) FROM delivery_outbox")) {
            if (!rows.next() || rows.getLong(1) + added > limit)
                throw new IllegalStateException("Delivery outbox full, retry later");
        }
    }

    /** Receipt, business row and all downstream tickets commit or roll back together. */
    public synchronized Result accept(AbstractMessage message, Collection<ClientMetadata> targets) {
        return transaction(() -> {
            String id = message.getUuid().toString();
            if (update("INSERT OR IGNORE INTO delivery_seen(mid) VALUES(?)", id) == 0)
                return Result.DUPLICATED;
            Result result = MessagePersistence.store(writer, message);
            if (result == Result.STORAGE_FAILURE) throw new SQLException("Cannot save " + id);
            if (result == Result.SUCCESS) {
                reserve(targets.size());
                for (ClientMetadata target : targets) {
                    insert(UUID.randomUUID(), id, target, null);
                }
            }
            return result;
        });
    }

    /** The publisher keeps a stable operation UUID and a self-contained ordinary request. */
    public synchronized void publish(UUID id, ClientMetadata target, byte[] body) {
        Objects.requireNonNull(body);
        transaction(() -> {
            reserve(1);
            insert(id, id.toString(), target, body);
            return null;
        });
    }

    private void insert(UUID ticket, String mid, ClientMetadata to, byte[] body) throws SQLException {
        update("INSERT INTO delivery_outbox(ticket,mid,host,port,body) VALUES(?,?,?,?,?)",
                ticket.toString(), mid, to.getAddress(), to.getPort(), body);
    }

    public synchronized void subscription(String app, String key, ClientMetadata target, boolean add) {
        transaction(() -> update(add
                ? "INSERT OR IGNORE INTO delivery_subscription(app,k,host,port) VALUES(?,?,?,?)"
                : "DELETE FROM delivery_subscription WHERE app=? AND k=? AND host=? AND port=?",
                app, key, target.getAddress(), target.getPort()));
    }

    @FunctionalInterface public interface Subscriber {
        void add(String app, String key, ClientMetadata target);
    }

    public synchronized void restore(Subscriber registrar) {
        try (Statement s = db.createStatement();
             ResultSet r = s.executeQuery("SELECT app,k,host,port FROM delivery_subscription")) {
            while (r.next()) registrar.add(r.getString(1), r.getString(2),
                    new ClientMetadata(r.getString(3), r.getInt(4)));
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public static final class Task {
        public final UUID ticket;
        public final UUID messageId;
        public final ClientMetadata target;
        public final int attempts;
        public final byte[] body;

        private Task(ResultSet row) throws SQLException {
            ticket = UUID.fromString(row.getString("ticket"));
            messageId = UUID.fromString(row.getString("mid"));
            target = new ClientMetadata(row.getString("host"), row.getInt("port"));
            attempts = row.getInt("attempts");
            body = row.getBytes("body");
        }
    }

    /** Advance deadlines BEFORE I/O. A crash leaves the tasks eligible after their deadline. */
    public synchronized List<Task> claim(long now, RetryPolicy policy) {
        return transaction(() -> {
            List<Task> batch = new ArrayList<>();
            try (PreparedStatement p = db.prepareStatement(
                    "SELECT * FROM delivery_outbox WHERE due<=? ORDER BY due,rowid LIMIT 64")) {
                p.setLong(1, now);
                try (ResultSet r = p.executeQuery()) {
                    while (r.next()) batch.add(new Task(r));
                }
            }
            for (Task task : batch)
                update("UPDATE delivery_outbox SET due=?,attempts=attempts+1 WHERE ticket=?",
                        now + policy.delayMillis(task.attempts), task.ticket.toString());
            return batch;
        });
    }

    public synchronized AbstractMessage read(UUID id) {
        return writer.getMessageService().getMessageByUuid(id);
    }

    public synchronized long pendingCount() {
        try (Statement s = db.createStatement();
             ResultSet rows = s.executeQuery("SELECT count(*) FROM delivery_outbox")) {
            if (!rows.next()) throw new IllegalStateException("Missing outbox count");
            return rows.getLong(1);
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public synchronized boolean confirm(UUID ticket) {
        return transaction(() -> update("DELETE FROM delivery_outbox WHERE ticket=?", ticket.toString()) == 1);
    }

    @Override public synchronized void close() { writer.close(); }
}
