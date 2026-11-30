package ripple.common.storage.memory;

import ripple.common.storage.*;
import ripple.common.entity.*;
import java.util.*;

/** Ephemeral backend for deterministic component tests. */
public final class MemoryStorage implements Storage {
    static final class State {
        int keep;
        final Map<List<String>,Item> items = new LinkedHashMap<>();
        final Map<UUID,AbstractMessage> messages = new LinkedHashMap<>();
        final Map<UUID,Ack> acks = new LinkedHashMap<>();
    }
    private final State state = new State();
    private final String location;
    private final ItemService items;
    private final MessageService messages;
    private final AckService acks;
    private final RecycleStrategy recycling;

    public MemoryStorage(String location, int keep) {
        this.location = location;
        state.keep = keep;
        MemoryFamilyFactory family = new MemoryFamilyFactory();
        items = family.items(state);
        messages = family.messages(state);
        acks = family.acknowledgements(state);
        recycling = family.recycling(state, keep);
    }
    public String getLocation() { return location; }
    public ItemService getItemService() { return items; }
    public MessageService getMessageService() { return messages; }
    public AckService getAckService() { return acks; }
    public RecycleStrategy getRecycleStrategy() { return recycling; }
    public void close() {
        synchronized (state) { state.items.clear(); state.messages.clear(); state.acks.clear(); }
    }
}

