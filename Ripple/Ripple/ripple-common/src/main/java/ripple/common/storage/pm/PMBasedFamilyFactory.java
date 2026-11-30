package ripple.common.storage.pm;

import ripple.common.storage.*;

final class PMBasedFamilyFactory implements StorageFamilyFactory<PMBasedStorage> {
    @Override public ItemService items(PMBasedStorage context) {
        return new PMBasedItemService(context);
    }
    @Override public MessageService messages(PMBasedStorage context) {
        return new PMBasedMessageService(context);
    }
    @Override public AckService acknowledgements(PMBasedStorage context) {
        return new PMBasedAckService(context);
    }
    @Override public RecycleStrategy recycling(PMBasedStorage context, int keep) {
        return new PMBasedMaxNumberRecycleStrategy(context, keep);
    }
}
