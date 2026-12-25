package ripple.server.core;

import org.junit.After;
import org.junit.Test;
import ripple.common.entity.AbstractMessage;
import ripple.common.entity.ClientMetadata;
import ripple.common.entity.Item;
import ripple.common.entity.NodeMetadata;
import ripple.common.entity.UpdateMessage;
import ripple.common.storage.sqlite.SqliteStorage;
import ripple.common.tcp.message.Result;
import ripple.server.core.overlay.Overlay;

import java.sql.Statement;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class NodePersistenceTest {
    private final AtomicInteger notifications = new AtomicInteger();
    private final AtomicInteger syncSubmissions = new AtomicInteger();
    private final Node node = new Node(1, new NoPeersOverlay(), ":memory:", "127.0.0.1") {
        @Override
        public void updateCpuLoad(long delay) {
        }
    };
    private final UpdateMessage update = new UpdateMessage("app", "key", "value", new Date(), 1);

    public NodePersistenceTest() {
        node.getExecutorService().shutdownNow();
        node.setExecutorService(new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {
            @Override
            public void execute(Runnable command) {
                syncSubmissions.incrementAndGet();
            }
        });
        node.getSubscription().put(new Item("app", "key"), Collections.singleton(new ClientMetadata("127.0.0.1", 8123)));
        node.setClientDispatcher((clients, message) -> {
            assertTrue(clients.contains(new ClientMetadata("127.0.0.1", 8123)));
            assertTrue(node.getStorage().getMessageService().exist(message.getUuid()));
            notifications.incrementAndGet();
            return true;
        });
    }

    @After
    public void closeResources() {
        node.getExecutorService().shutdownNow();
        node.getStorage().close();
    }

    @Test
    public void messageInsertFailureDoesNotStartAckNotifyOrSchedule() throws Exception {
        rejectInsertsInto("message");

        assertEquals(Result.STORAGE_FAILURE, node.propagateMessage(update));
        assertFalse(node.put("app", "key", "another value"));
        assertFalse(node.delete("app", "key"));
        assertNotNull(node.getStorage().getItemService().getItem("app", "key"));
        assertNoSideEffects();
    }

    @Test
    public void itemInsertFailureDoesNotProceedToMessageInsert() throws Exception {
        rejectInsertsInto("item");

        assertEquals(Result.STORAGE_FAILURE, node.propagateMessage(update));
        assertNull(node.getStorage().getItemService().getItem("app", "key"));
        assertNoSideEffects();
    }

    @Test
    public void successfulMessageNotifiesOnceAndDuplicateHasNoSideEffects() {
        assertEquals(Result.SUCCESS, node.propagateMessage(update));
        assertEquals(Result.DUPLICATED, node.propagateMessage(update));

        assertTrue(node.getStorage().getMessageService().exist(update.getUuid()));
        assertNotNull(node.getStorage().getAckService().getAck(update.getUuid()));
        // Replication now reserves commit order synchronously, before asynchronous socket processing.
        assertEquals(0, syncSubmissions.get());
        assertEquals(1, notifications.get());
    }

    private void rejectInsertsInto(String table) throws Exception {
        SqliteStorage storage = (SqliteStorage) node.getStorage();
        try (Statement statement = storage.getConnection().createStatement()) {
            statement.execute("CREATE TRIGGER reject_insert BEFORE INSERT ON " + table
                    + " BEGIN SELECT RAISE(IGNORE); END");
        }
    }

    private void assertNoSideEffects() {
        assertFalse(node.getStorage().getMessageService().exist(update.getUuid()));
        assertNull(node.getStorage().getAckService().getAck(update.getUuid()));
        assertEquals(0, syncSubmissions.get());
        assertEquals(0, notifications.get());
    }

    private static final class NoPeersOverlay implements Overlay {
        @Override
        public void buildOverlay(List<NodeMetadata> nodes) {
        }

        @Override
        public List<NodeMetadata> calculateNodesToSync(AbstractMessage message, NodeMetadata source, NodeMetadata from, NodeMetadata current) {
            return Collections.emptyList();
        }

        @Override
        public List<NodeMetadata> calculateNodesToCollectAck(AbstractMessage message) {
            return Collections.emptyList();
        }
    }
}
