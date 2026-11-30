package ripple.common.storage.dir;

import ripple.common.storage.*;

final class DirBasedFamilyFactory implements StorageFamilyFactory<DirBasedStorage> {
    @Override public ItemService items(DirBasedStorage context) {
        return new DirBasedItemService(context);
    }
    @Override public MessageService messages(DirBasedStorage context) {
        return new DirBasedMessageService(context);
    }
    @Override public AckService acknowledgements(DirBasedStorage context) {
        return new DirBasedAckService(context);
    }
    @Override public RecycleStrategy recycling(DirBasedStorage context, int keep) {
        return new DirBasedMaxNumberRecycleStrategy(context, keep);
    }
}
