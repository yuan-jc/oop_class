package ripple.common.storage;

import ripple.common.config.RippleConfig;

import java.util.*;
import java.util.function.BiFunction;
import ripple.common.storage.sqlite.SqliteStorage;
import ripple.common.storage.dir.DirBasedStorage;
import ripple.common.storage.pm.PMBasedStorage;
import ripple.common.storage.memory.MemoryStorage;

public final class StorageBackends {
    private static final Map<String, BiFunction<String,Integer,Storage>> BACKENDS = new HashMap<>();
    static {
        BACKENDS.put("sqlite", SqliteStorage::new);
        BACKENDS.put("dir", DirBasedStorage::new);
        BACKENDS.put("memory", MemoryStorage::new);
        BACKENDS.put("pm", (location, keep) -> {
            String cache = RippleConfig.get("ripple.storage.cacheLocation", null);
            if (cache == null || cache.trim().isEmpty()) throw new IllegalArgumentException("PM requires ripple.storage.cacheLocation");
            return new PMBasedStorage(location, cache, keep);
        });
    }
    private StorageBackends() {}
    public static Storage configured(String location, int keep) {
        return open(RippleConfig.get("ripple.storage.backend", "sqlite"), location, keep);
    }
    public static Storage open(String backend, String location, int keep) {
        BiFunction<String,Integer,Storage> opener = BACKENDS.get(backend);
        if (opener == null) throw new IllegalArgumentException("Unknown storage backend: " + backend);
        if (keep < 1) throw new IllegalArgumentException("Message retention must be positive");
        return opener.apply(location, keep);
    }
}
