package ripple.common.storage;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import ripple.common.entity.UpdateMessage;
import java.util.*;
import static org.junit.Assert.*;

public class StorageFamilyContractTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private void exercise(String backend) throws Exception {
        String location = temp.getRoot().toPath().resolve(backend).toString();
        Storage s=StorageBackends.open(backend,location,1);
        try {
            assertTrue(s.getItemService().newItem("lab","theme"));
            UpdateMessage first=new UpdateMessage("lab","theme","light",new Date(1000),1);
            UpdateMessage last=new UpdateMessage("lab","theme","dark",new Date(2000),1);
            assertTrue(s.getMessageService().newMessage(first));
            assertTrue(s.getAckService().initAck(first.getUuid(),Arrays.asList(1,2)));
            s.getAckService().recordAck(first.getUuid(),1);
            assertTrue(s.getAckService().getAck(first.getUuid()).getAckNodes().contains(1));
            assertTrue(s.getMessageService().newMessage(last));
            assertNotNull(s.getItemService().getItem("lab","theme"));
            s.getRecycleStrategy().recycle("lab","theme");
            assertFalse(s.getMessageService().exist(first.getUuid()));
            assertNull(s.getAckService().getAck(first.getUuid()));
            assertEquals("dark",((UpdateMessage)s.getMessageService().getMessageByUuid(last.getUuid())).getValue());
            System.out.println("PASS "+backend+" item=lab/theme latest=dark oldMessage=absent oldAck=absent");
        } finally { s.close(); }
    }
    @Test public void sqlite() throws Exception { exercise("sqlite"); }
    @Test public void directory() throws Exception { exercise("dir"); }
    @Test public void memory() throws Exception { exercise("memory"); }
    @Test(expected=IllegalArgumentException.class) public void rejectsUnknownBackend() { StorageBackends.open("missing","unused",1); }
    @Test public void sessionsAreIsolated() {
        Storage a=StorageBackends.open("memory","same",1), b=StorageBackends.open("memory","same",1);
        try { a.getItemService().newItem("lab","theme"); assertNull(b.getItemService().getItem("lab","theme")); }
        finally { a.close(); b.close(); }
    }
}

