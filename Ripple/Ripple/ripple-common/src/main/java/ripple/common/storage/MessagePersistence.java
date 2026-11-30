package ripple.common.storage;

import ripple.common.entity.AbstractMessage;
import ripple.common.tcp.message.Result;

/** Shared local write and duplicate-checking rules for SYNC receivers. */
public final class MessagePersistence {
    private MessagePersistence() {
    }

    public static Result store(Storage storage, AbstractMessage message) {
        ItemService items = storage.getItemService();
        MessageService messages = storage.getMessageService();
        if (messages.exist(message.getUuid())) {
            return Result.DUPLICATED;
        }

        String application = message.getApplicationName();
        String key = message.getKey();
        if (items.getItem(application, key) == null && !items.newItem(application, key)
                && items.getItem(application, key) == null) {
            return Result.STORAGE_FAILURE;
        }

        if (messages.newMessage(message)) {
            return Result.SUCCESS;
        }
        // Another receiver may have inserted the same UUID after the first check.
        return messages.exist(message.getUuid()) ? Result.DUPLICATED : Result.STORAGE_FAILURE;
    }
}
