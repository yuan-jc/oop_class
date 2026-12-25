package ripple.common.config;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Fixed, opt-in local demo settings. Never writes the normal ripple.properties. */
public final class DemoSettings {
    public static final Map<String, String[]> OPTIONS = new LinkedHashMap<>();
    static {
        OPTIONS.put("demo.server.backend", new String[]{"sqlite", "dir", "memory", "pm"});
        OPTIONS.put("demo.client.backend", new String[]{"sqlite", "dir", "memory", "pm"});
        OPTIONS.put("ripple.wire.packedFrame", new String[]{"false", "true"});
        OPTIONS.put("ripple.wire.frameCompression", new String[]{"false", "true"});
        OPTIONS.put("ripple.wire.compact", new String[]{"false", "true"});
        OPTIONS.put("ripple.sync.mode", new String[]{"single", "batch"});
        OPTIONS.put("ripple.delivery.mode", new String[]{"unordered", "ordered", "key-ordered"});
    }
    private DemoSettings() {}
    public static boolean enabled() { return "true".equals(System.getProperty("ripple.demo")); }
    public static Path file() { return Paths.get("").toAbsolutePath().resolve("ripple.properties"); }
    public static Properties read() throws IOException {
        return read(file());
    }
    private static Properties read(Path path) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) { p.load(r); }
        return p;
    }
    public static String value(Properties p, String key) { return p.getProperty(key, OPTIONS.get(key)[0]); }
    public static void validate(Properties p) {
        for (Map.Entry<String,String[]> e : OPTIONS.entrySet()) {
            if (!Arrays.asList(e.getValue()).contains(value(p, e.getKey())))
                throw new IllegalArgumentException("非法配置：" + e.getKey());
        }
        if ("true".equals(value(p, "ripple.wire.frameCompression")) && !"true".equals(value(p, "ripple.wire.packedFrame")))
            throw new IllegalArgumentException("帧压缩需要先启用 packedFrame。");
        for (String role : Arrays.asList("server", "client")) {
            if ("pm".equals(value(p, "demo." + role + ".backend")) && !"true".equals(p.getProperty("demo.pm.ready")))
                throw new IllegalArgumentException("PM 需要本机依赖确认。阅读用法后在演示配置中设置 demo.pm.ready=true；缺少 JNI 库时实际使用文件系统回退。");
        }
    }
    public static void initialize(String role) {
        if (!enabled()) return;
        try {
            // Both JVMs read the same launcher-owned snapshot, even if a UI saves
            // new pending settings between server and client startup.
            Properties p = read(file().resolveSibling("startup.properties"));
            validate(p);
            // Demo settings explicitly override inherited delivery/sync environment choices.
            for (String key : OPTIONS.keySet()) if (key.startsWith("ripple.")) System.setProperty(key, value(p, key));
            String backend = value(p, "demo." + role + ".backend");
            System.setProperty("ripple.storage.backend", backend);
            Path data = file().getParent().resolve("data").resolve(role).resolve(backend);
            Files.createDirectories(data);
            System.setProperty("storageLocation", data.resolve(backend.equals("sqlite") ? "database.sqlite" : "store").toString());
            System.setProperty("ripple.storage.cacheLocation", data.resolve("pm-cache").toString());
        } catch (IOException e) { throw new IllegalStateException("Cannot load local demo settings", e); }
    }
    public static synchronized void save(String role, Properties submitted, String revision) throws IOException {
        if (!enabled()) throw new IllegalStateException("仅限本地演示启动器");
        try (FileChannel channel = FileChannel.open(file().resolveSibling("settings.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            Properties current = read();
            if (!revision(current).equals(revision)) throw new IllegalArgumentException("配置已在另一页面更新，请刷新后再保存。");
            for (String key : submitted.stringPropertyNames()) {
                if (!OPTIONS.containsKey(key) || key.equals("demo." + (role.equals("server") ? "client" : "server") + ".backend")
                        || (role.equals("client") && (key.startsWith("ripple.sync.") || key.startsWith("ripple.delivery."))))
                    throw new IllegalArgumentException("不允许修改：" + key);
                current.setProperty(key, submitted.getProperty(key));
            }
            validate(current);
            Path temp = Files.createTempFile(file().getParent(), "settings-", ".tmp");
            try {
                try (Writer w = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) { current.store(w, "Local demo only; restart both processes to apply"); }
                Files.move(temp, file(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(temp); }
        }
    }
    public static String revision(Properties p) {
        // Compare complete sorted settings, including options outside the UI allowlist.
        return UUID.nameUUIDFromBytes(new TreeMap<Object,Object>(p).toString().getBytes(StandardCharsets.UTF_8)).toString();
    }
    public static String escape(String s) { return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }
}
