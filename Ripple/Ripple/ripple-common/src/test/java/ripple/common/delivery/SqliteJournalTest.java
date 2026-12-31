package ripple.common.delivery;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import ripple.common.entity.*;
import ripple.common.storage.sqlite.SqliteStorage;
import ripple.common.tcp.message.Result;

import java.io.File;
import java.util.*;

import static org.junit.Assert.*;

public class SqliteJournalTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final ClientMetadata a = new ClientMetadata("127.0.0.1", 9001);
    private final ClientMetadata b = new ClientMetadata("127.0.0.1", 9002);

    private UpdateMessage update(int index) {
        return new UpdateMessage("demo", "theme", "value-" + index, new Date(index), 1);
    }

    @Test public void targetInsertionFailureRollsBackMessageReceiptAndOtherTickets() throws Exception {
        try (SqliteJournal j = new SqliteJournal(temp.newFile().getAbsolutePath())) {
            UpdateMessage m = update(1);
            // Violate UNIQUE(mid,host,port) on the second target after the first insert.
            assertThrows(IllegalStateException.class, () -> j.accept(m, Arrays.asList(a, a)));
            assertNull(j.read(m.getUuid()));
            assertTrue(j.claim(100, n -> 1).isEmpty());
            assertEquals(Result.SUCCESS, j.accept(m, Collections.singleton(a)));
            assertEquals(1, j.claim(101, n -> 1).size());
        }
    }

    @Test public void unconfirmedVersionSurvivesReadsThenDedupSurvivesRecycling() throws Exception {
        String file = temp.newFile().getAbsolutePath();
        SqliteStorage db = new SqliteStorage(file, 3);
        try {
            SqliteJournal j = db.journal();
            UpdateMessage first = update(1);
            assertEquals(Result.SUCCESS, j.accept(first, Arrays.asList(a, b)));
            List<SqliteJournal.Task> tasks = j.claim(0, n -> 2);
            assertEquals(2, tasks.size());
            assertTrue(j.confirm(tasks.get(0).ticket));
            assertFalse(j.confirm(tasks.get(0).ticket));
            for (int i = 2; i <= 7; i++) assertEquals(Result.SUCCESS, j.accept(update(i), Collections.emptyList()));
            db.getMessageService().findMessages("demo", "theme");
            assertNotNull(j.read(first.getUuid()));
            assertTrue(j.confirm(tasks.get(1).ticket));
            assertEquals(3, db.getMessageService().findMessages("demo", "theme").size());
            assertNull(j.read(first.getUuid()));
            assertEquals(Result.DUPLICATED, j.accept(first, Arrays.asList(a,b)));
            assertTrue(j.claim(5, n -> 1).isEmpty());
        } finally { db.close(); }
    }

    @Test public void restartRestoresOnlyUnconfirmedTargetsAndHonorsDeadline() throws Exception {
        String file = temp.newFile().getAbsolutePath();
        UpdateMessage m = update(0);
        UUID remaining;
        try (SqliteJournal j = new SqliteJournal(file)) {
            j.accept(m, Arrays.asList(a,b));
            List<SqliteJournal.Task> tasks = j.claim(10, n -> 500);
            remaining = tasks.get(1).ticket;
            j.confirm(tasks.get(0).ticket);
        }
        try (SqliteJournal j = new SqliteJournal(file)) {
            assertTrue(j.claim(509, n -> 500).isEmpty());
            List<SqliteJournal.Task> tasks = j.claim(510, n -> 500);
            assertEquals(1, tasks.size());
            assertEquals(remaining, tasks.get(0).ticket);
            assertEquals(1, tasks.get(0).attempts);
            assertEquals(m.getUuid(), tasks.get(0).messageId);
            assertEquals(Result.DUPLICATED, j.accept(m, Arrays.asList(a,b)));
        }
    }

    @Test public void claimIsBoundedAndLaterWorkCannotStarve() throws Exception {
        try (SqliteJournal j = new SqliteJournal(temp.newFile().getAbsolutePath())) {
            for (int i = 0; i < 65; i++) j.publish(UUID.randomUUID(), a, new byte[]{1});
            assertEquals(64, j.claim(1, n -> 500).size());
            assertEquals(1, j.claim(1, n -> 500).size());
            assertTrue(j.claim(2, n -> 500).isEmpty());
        }
    }

    @Test public void subscriptionsSurviveRestartAndCanBeRemoved() throws Exception {
        String file = temp.newFile().getAbsolutePath();
        try (SqliteJournal j = new SqliteJournal(file)) {
            j.subscription("app", "k", a, true);
            j.subscription("app", "k", b, true);
            j.subscription("app", "k", a, false);
        }
        try (SqliteJournal j = new SqliteJournal(file)) {
            List<ClientMetadata> found = new ArrayList<>();
            j.restore((app,k,target) -> found.add(target));
            assertEquals(Collections.singletonList(b), found);
        }
    }

    @Test public void receiptSuppressesIncrementReplayAcrossRestart() throws Exception {
        String file = temp.newFile().getAbsolutePath();
        IncrementalUpdateMessage inc = new IncrementalUpdateMessage("demo", "count",
                UUID.randomUUID(), "add", "10", new Date(1), 1);
        try (SqliteJournal j = new SqliteJournal(file)) {
            assertEquals(Result.SUCCESS, j.accept(inc, Collections.singleton(a)));
        }
        try (SqliteJournal j = new SqliteJournal(file)) {
            assertEquals(Result.DUPLICATED, j.accept(inc, Collections.singleton(a)));
            assertEquals(1, j.claim(0, n -> 1).size());
        }
    }

    @Test public void capacityRejectsNewWorkButAllowsDuplicationAndRecovery() throws Exception {
        try (SqliteJournal j = new SqliteJournal(temp.newFile().getAbsolutePath(), 1)) {
            UpdateMessage first = update(1), later = update(2);
            List<ClientMetadata> targets = Collections.singletonList(a);
            assertEquals(Result.SUCCESS, j.accept(first, targets));
            assertEquals(Result.DUPLICATED, j.accept(first, targets));
            assertThrows(IllegalStateException.class, () -> j.accept(later, targets));
            assertNull(j.read(later.getUuid()));
            assertThrows(IllegalStateException.class, () -> j.publish(UUID.randomUUID(), a, new byte[]{1}));
            assertTrue(j.confirm(j.claim(0, n -> 500).get(0).ticket));
            assertEquals(Result.SUCCESS, j.accept(later, targets));
        }
    }

    @Test public void invalidStorageIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new SqliteJournal(":memory:"));
    }

    @Test public void compareLocalOutboxCosts() throws Exception {
        String text = String.join("", Collections.nCopies(1024, "x"));
        List<ClientMetadata> targets = Arrays.asList(a,b);
        for (int trial = 0; trial < 3; trial++) {
            for (int i = 0; i < 3; i++) {
                int count = (trial + i) % 3;
                File file = temp.newFile();
                try (SqliteJournal j = new SqliteJournal(file.getAbsolutePath())) {
                    long size = file.length();
                    long start = System.nanoTime();
                    for (int n = 0; n < 128; n++) {
                        UpdateMessage msg = new UpdateMessage("demo", "k" + n, text, new Date(n), 1);
                        assertEquals(Result.SUCCESS, j.accept(msg, targets.subList(0,count)));
                    }
                    double time = (System.nanoTime() - start) / 1e6;
                    long growth = file.length() - size;
                    int claimed = 0;
                    for (int n = 0; n < count * 2; n++) claimed += j.claim(1, k -> 500).size();
                    assertEquals(count * 128, claimed);
                    System.out.printf(Locale.ROOT, "OUTBOX trial=%d targets=%d rows=%d growth=%d commitMs=%.2f%n",
                            trial+1, count, claimed, growth, time);
                }
            }
        }
    }
}
