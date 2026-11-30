package ripple.common.storage.memory;

import ripple.common.entity.*;
import ripple.common.storage.*;
import ripple.common.storage.memory.MemoryStorage.State;
import java.util.*;
import java.util.stream.Collectors;

final class MemoryFamilyFactory implements StorageFamilyFactory<State> {
    public ItemService items(State s) {
        return new ItemService() {
            public Item getItem(String app, String key) {
                synchronized (s) { return s.items.get(Arrays.asList(app,key)); }
            }
            public List<Item> getAllItems() {
                synchronized (s) { return new ArrayList<>(s.items.values()); }
            }
            public boolean newItem(String app, String key) {
                synchronized (s) { s.items.putIfAbsent(Arrays.asList(app,key), new Item(app,key)); return true; }
            }
        };
    }
    private static List<AbstractMessage> forKey(State s, String app, String key) {
        return s.messages.values().stream().filter(m -> app.equals(m.getApplicationName()) && key.equals(m.getKey()))
            .sorted(Comparator.comparing(AbstractMessage::getLastUpdate).reversed()).collect(Collectors.toList());
    }
    public MessageService messages(State s) {
        return new MessageService() {
            public boolean newMessage(AbstractMessage m) {
                synchronized (s) {
                    s.items.putIfAbsent(Arrays.asList(m.getApplicationName(),m.getKey()),new Item(m.getApplicationName(),m.getKey()));
                    return s.messages.putIfAbsent(m.getUuid(),m)==null;
                }
            }
            public boolean exist(UUID id) { synchronized (s) { return s.messages.containsKey(id); } }
            public AbstractMessage getMessageByUuid(UUID id) { synchronized (s) { return s.messages.get(id); } }
            public List<AbstractMessage> findMessages(String app, String key) { synchronized (s) { recycling(s,s.keep).recycle(app,key); return forKey(s,app,key); } }
        };
    }
    public AckService acknowledgements(State s) {
        return new AckService() {
            public boolean initAck(UUID id, List<Integer> nodes) {
                synchronized (s) {
                    Ack a = new Ack(); a.setMessageUuid(id); a.setNodeList(new HashSet<>(nodes)); a.setAckNodes(new HashSet<>());
                    return s.acks.putIfAbsent(id,a)==null;
                }
            }
            public Ack getAck(UUID id) { synchronized (s) { return s.acks.get(id); } }
            public List<Ack> getAllAcks() { synchronized (s) { return new ArrayList<>(s.acks.values()); } }
            public boolean recordAck(UUID id, int node) {
                synchronized(s) { Ack a=s.acks.get(id); return a!=null && a.getNodeList().contains(node) && a.getAckNodes().add(node); }
            }
            public boolean removeAck(UUID id) { synchronized (s) { return s.acks.remove(id)!=null; } }
        };
    }
    public RecycleStrategy recycling(State s, int keep) {
        return (app,key) -> {
            synchronized (s) {
                List<AbstractMessage> ordered=forKey(s,app,key);
                if (ordered.size()<=keep) return;
                Date cutoff=ordered.get(keep-1).getLastUpdate();
                for (AbstractMessage m: ordered) if (m.getLastUpdate().before(cutoff)) {
                    s.messages.remove(m.getUuid()); s.acks.remove(m.getUuid());
                }
            }
        };
    }
}

