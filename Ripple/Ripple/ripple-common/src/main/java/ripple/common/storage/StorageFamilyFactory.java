package ripple.common.storage;

/** C is the backend context shared by the four products of one session. */
public interface StorageFamilyFactory<C> {
    ItemService items(C context);
    MessageService messages(C context);
    AckService acknowledgements(C context);
    RecycleStrategy recycling(C context, int keep);
}
