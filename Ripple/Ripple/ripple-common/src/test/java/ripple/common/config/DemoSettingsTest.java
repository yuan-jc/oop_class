package ripple.common.config;

import org.junit.Test;
import ripple.common.entity.Item;
import ripple.common.helper.ExistingConfigPicker;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class DemoSettingsTest {
    @Test public void validatesEnumsCompressionAndPmAcknowledgement() {
        Properties p = new Properties();
        DemoSettings.validate(p);
        for (String key : DemoSettings.OPTIONS.keySet()) {
            p.setProperty(key, "invalid");
            expectInvalid(p); p.remove(key);
        }
        p.setProperty("ripple.wire.frameCompression", "true"); expectInvalid(p);
        p.setProperty("ripple.wire.packedFrame", "true"); DemoSettings.validate(p);
        p.setProperty("demo.client.backend", "pm"); expectInvalid(p);
        p.setProperty("demo.pm.ready", "true"); DemoSettings.validate(p);
    }
    private static void expectInvalid(Properties p) {
        try { DemoSettings.validate(p); fail("Expected invalid settings"); } catch (IllegalArgumentException expected) { }
    }
    @Test public void pickerEscapesUntrustedConfigNames() {
        String h = ExistingConfigPicker.render(Arrays.asList(new Item("<script>", "'\"&")));
        assertFalse(h.contains("<script>")); assertTrue(h.contains("&lt;script&gt;"));
        assertTrue(h.contains("&#39;&quot;&amp;"));
    }
    @Test public void fixedFileSaveAndStartupInIsolatedProcess() throws Exception {
        Path dir = Files.createTempDirectory("ripple demo 测试 ");
        Files.write(dir.resolve("ripple.properties"), Arrays.asList("custom.option=preserved", "demo.server.backend=dir"), StandardCharsets.UTF_8);
        Files.copy(dir.resolve("ripple.properties"), dir.resolve("startup.properties"));
        String javaExe = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("java.class.path");
        String[] entries = cp.split(java.io.File.pathSeparator);
        for (int i = 0; i < entries.length; i++) entries[i] = Paths.get(entries[i]).toAbsolutePath().toString();
        Process p = new ProcessBuilder(javaExe, "-Dripple.demo=true", "-cp", String.join(java.io.File.pathSeparator, entries), SaveProbe.class.getName())
                .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("result.log").toFile()).start();
        assertTrue("Probe timed out", p.waitFor(20, TimeUnit.SECONDS));
        assertEquals(new String(Files.readAllBytes(dir.resolve("result.log")), StandardCharsets.UTF_8), 0, p.exitValue());
    }
    public static class SaveProbe {
        public static void main(String[] args) throws Exception {
            // A pending save before the second JVM starts must not change the
            // pair's frozen startup choices.
            Properties pending = DemoSettings.read();
            pending.setProperty("ripple.wire.compact", "true");
            try (Writer w = Files.newBufferedWriter(DemoSettings.file(), StandardCharsets.UTF_8)) { pending.store(w, "pending during startup"); }
            DemoSettings.initialize("server");
            assertEquals("dir", RippleConfig.get("ripple.storage.backend", null));
            assertTrue(System.getProperty("storageLocation").endsWith("store"));
            Properties before = DemoSettings.read(), update = new Properties();
            update.setProperty("ripple.wire.compact", "false");
            DemoSettings.save("server", update, DemoSettings.revision(before));
            assertEquals("preserved", DemoSettings.read().getProperty("custom.option"));
            // Saving pending settings must never mutate the running factory input.
            assertEquals("false", RippleConfig.get("ripple.wire.compact", null));
            try { DemoSettings.save("server", update, DemoSettings.revision(before)); fail(); } catch (IllegalArgumentException expected) { }
            update.clear(); update.setProperty("storageLocation", "escape");
            try { DemoSettings.save("server", update, DemoSettings.revision(DemoSettings.read())); fail(); } catch (IllegalArgumentException expected) { }
            update.clear(); update.setProperty("ripple.sync.mode", "batch");
            try { DemoSettings.save("client", update, DemoSettings.revision(DemoSettings.read())); fail(); } catch (IllegalArgumentException expected) { }
        }
    }
}
