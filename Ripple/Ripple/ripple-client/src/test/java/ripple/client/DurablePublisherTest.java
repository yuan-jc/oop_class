package ripple.client;

import org.junit.Test;
import ripple.common.delivery.SqliteJournal;
import ripple.common.entity.ClientMetadata;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import ripple.common.tcp.Message;
import ripple.common.tcp.message.*;
import java.util.UUID;
import static org.junit.Assert.*;

public class DurablePublisherTest {
    @Test public void decoratorRestoresOriginalRequestAfterPublisherRestart() throws Exception {
        Path db = Files.createTempFile("durable-publisher", ".db");
        PutRequest put = new PutRequest();
        put.setUuid(UUID.randomUUID());
        put.setApplicationName("demo");
        put.setKey("theme");
        put.setValue("dark");
        ClientMetadata target = new ClientMetadata("127.0.0.1", 12345);
        try (SqliteJournal journal = new SqliteJournal(db.toString())) {
            new DurablePublisher(journal, (peer, m) -> fail("sent before startup")).submit(target, put);
        }
        try (SqliteJournal journal = new SqliteJournal(db.toString())) {
            LinkedBlockingQueue<Message> sent = new LinkedBlockingQueue<>();
            DurablePublisher publisher = new DurablePublisher(journal, (peer,m) -> {
                if (target.equals(peer)) sent.add(m);
            });
            try {
                publisher.start();
                Message restored = sent.poll(5, TimeUnit.SECONDS);
                assertNotNull(restored);
                assertEquals(put.getUuid(), restored.getUuid());
                assertEquals("dark", ((PutRequest) restored).getValue());
                publisher.confirmed(restored.getUuid());
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (journal.pendingCount() != 0) {
                    assertTrue(System.nanoTime() < until);
                    Thread.sleep(10);
                }
            } finally { publisher.stop(); }
        } finally { Files.deleteIfExists(db); }
    }

    @Test public void persistRequestsIndependentlyOfCompactWire() {
        String old = System.getProperty("ripple.wire.compact");
        try {
            System.setProperty("ripple.wire.compact", "true");
            IncrementalUpdateRequest inc = new IncrementalUpdateRequest();
            inc.setBaseMessageUuid(UUID.randomUUID());
            inc.setAtomicOperation("add");
            inc.setApplicationName("demo");
            inc.setKey("counter");
            inc.setValue("10");
            PutRequest put = new PutRequest();
            put.setApplicationName("demo");
            put.setKey("theme");
            put.setValue("深色");
            DeleteRequest del = new DeleteRequest();
            del.setApplicationName("demo");
            del.setKey("theme");
            for (Message m : new Message[]{inc, put, del}) {
                m.setUuid(UUID.randomUUID());
                byte[] body = DurablePublisher.encode(m);
                System.setProperty("ripple.wire.compact", "false");
                Message restored = DurablePublisher.decode(body);
                assertEquals(m.getUuid(), restored.getUuid());
                assertEquals(m.getType(), restored.getType());
                assertArrayEquals(body, DurablePublisher.encode(restored));
                System.setProperty("ripple.wire.compact", "true");
            }
        } finally {
            if (old == null) System.clearProperty("ripple.wire.compact");
            else System.setProperty("ripple.wire.compact", old);
        }
    }
}
