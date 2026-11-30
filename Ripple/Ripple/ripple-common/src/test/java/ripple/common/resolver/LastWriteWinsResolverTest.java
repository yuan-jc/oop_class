package ripple.common.resolver;

import org.junit.Test;
import ripple.common.entity.Constants;
import ripple.common.entity.DeleteMessage;
import ripple.common.entity.IncrementalUpdateMessage;
import ripple.common.entity.Item;
import ripple.common.entity.UpdateMessage;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class LastWriteWinsResolverTest {
    private final MessageBasedResolver resolver = new LastWriteWinsResolver();
    private final Item item = new Item("app", "key");

    @Test
    public void newestWinsEvenWhenMoreThanThirtyDaysApart() {
        UpdateMessage old = update("old", 0);
        UpdateMessage newest = update("new", TimeUnit.DAYS.toMillis(30));
        resolver.merge(item, Arrays.asList(newest, old));
        assertEquals("new", item.getValue());
        resolver.merge(item, Arrays.asList(old, newest));
        assertEquals("new", item.getValue());
    }

    @Test
    public void emptyHistoryDoesNotClearCurrentValue() {
        item.setValue("already present");
        resolver.merge(item, Collections.emptyList());
        assertEquals("already present", item.getValue());
    }

    @Test
    public void equalTimestampsKeepTheFirstMessage() {
        resolver.merge(item, Arrays.asList(update("first", 10), update("second", 10)));
        assertEquals("first", item.getValue());
    }

    @Test
    public void latestDeleteClearsValueAndIncrementalUpdateStillUsesItsBase() {
        UpdateMessage base = update("a", 10);
        IncrementalUpdateMessage append = new IncrementalUpdateMessage("app", "key", base.getUuid(),
                Constants.ATOMIC_OPERATION_ADD_ENTRY, "b", new Date(20), 1);
        resolver.merge(item, Arrays.asList(append, base));
        assertEquals("ab", item.getValue());

        DeleteMessage delete = new DeleteMessage("app", "key", new Date(30), 1);
        resolver.merge(item, Arrays.asList(base, append, delete));
        assertNull(item.getValue());
    }

    private static UpdateMessage update(String value, long timestamp) {
        return new UpdateMessage("app", "key", value, new Date(timestamp), 1);
    }
}
