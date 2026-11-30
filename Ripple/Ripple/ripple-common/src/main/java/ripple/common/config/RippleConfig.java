package ripple.common.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/** External settings are loaded once per process. JVM overrides remain available for existing launchers. */
public final class RippleConfig {
    private static final Properties SETTINGS = load();

    private RippleConfig() {}

    private static Properties load() {
        Path directory = Paths.get("").toAbsolutePath().normalize();
        Path path = directory.resolve("ripple.properties");
        Properties settings = new Properties();
        if (Files.notExists(path) && directory.getFileName() != null) {
            String module = directory.getFileName().toString();
            if (module.equals("ripple-client") || module.equals("ripple-server") || module.equals("ripple-common")) {
                path = directory.getParent().resolve("ripple.properties");
            }
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            settings.load(reader);
        } catch (NoSuchFileException missing) {
            return settings;
        } catch (IOException | IllegalArgumentException error) {
            throw new IllegalStateException("Cannot read Ripple configuration " + path, error);
        }
        return settings;
    }

    public static String get(String key, String fallback) {
        String value = System.getProperty(key, SETTINGS.getProperty(key, fallback));
        return value == null ? null : value.trim();
    }

    public static boolean enabled(String key) {
        String value = get(key, "false");
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw new IllegalArgumentException(key + " must be true or false: " + value);
    }
}
