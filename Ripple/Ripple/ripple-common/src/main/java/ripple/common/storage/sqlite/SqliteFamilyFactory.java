package ripple.common.storage.sqlite;

import ripple.common.storage.*;

final class SqliteFamilyFactory implements StorageFamilyFactory<SqliteStorage> {
    @Override public ItemService items(SqliteStorage context) {
        return new SqliteItemService(context);
    }
    @Override public MessageService messages(SqliteStorage context) {
        return new SqliteMessageService(context);
    }
    @Override public AckService acknowledgements(SqliteStorage context) {
        return new SqliteAckService(context);
    }
    @Override public RecycleStrategy recycling(SqliteStorage context, int keep) {
        return new SqliteMaxNumberRecycleStrategy(context, keep);
    }
}
