package com.cutepzy.supermc.core.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigEditorTest {
    @TempDir
    Path dir;

    private static Map<String, String> edits(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void tomlPreservesCommentsAndSections() throws Exception {
        Path file = dir.resolve("demo.toml");
        Files.writeString(file, "# 顶部注释\nenabled = true # 开关\n[general]\nname = \"Steve\" # 名字\nvalue = 10\n");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.TOML, doc.format());
        assertEquals(3, doc.entries().size());
        assertEquals("true", doc.entries().get(0).value());
        assertEquals("general.name", doc.entries().get(1).key());
        assertEquals("Steve", doc.entries().get(1).value());

        doc.save(edits("general.name", "Alex \"A\"", "enabled", "false", "general.value", "20"));
        String out = Files.readString(file);
        assertTrue(out.contains("# 顶部注释"));
        assertTrue(out.contains("enabled = false # 开关"));
        assertTrue(out.contains("name = \"Alex \\\"A\\\"\" # 名字"));
        assertTrue(out.contains("value = 20"));
        assertTrue(Files.exists(dir.resolve("demo.toml.supermc.bak")));
    }

    @Test
    void yamlPreservesCommentsAndList() throws Exception {
        Path file = dir.resolve("demo.yml");
        Files.writeString(file, "# 注释\ngeneral:\n  enabled: true # 开关\n  name: \"Steve\"\nlist:\n  - a\n  - b\n");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.YAML, doc.format());
        assertEquals("general.enabled", doc.entries().get(0).key());
        assertEquals("true", doc.entries().get(0).value());
        assertEquals("general.name", doc.entries().get(1).key());

        doc.save(edits("general.enabled", "false", "general.name", "Alex"));
        String out = Files.readString(file);
        assertTrue(out.contains("enabled: false # 开关"));
        assertTrue(out.contains("name: \"Alex\""));
        assertTrue(out.contains("  - a"));
        assertTrue(out.contains("# 注释"));
    }

    @Test
    void jsonEditsRoundTrip() throws Exception {
        Path file = dir.resolve("demo.json");
        Files.writeString(file, "{\"a\":1,\"b\":{\"c\":\"x\"}}");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.JSON, doc.format());
        assertEquals(2, doc.entries().size());

        doc.save(edits("a", "2", "b.c", "y"));
        String out = Files.readString(file);
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) com.cutepzy.supermc.core.json.MiniJson.parse(out);
        assertEquals(2L, root.get("a"));
        assertEquals("y", ((Map<?, ?>) root.get("b")).get("c"));
    }

    @Test
    void propertiesEdit() throws Exception {
        Path file = dir.resolve("demo.properties");
        Files.writeString(file, "# c\nkey=old\nother = 1\n");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.PROPERTIES, doc.format());
        assertEquals("old", doc.entries().get(0).value());
        doc.save(edits("key", "new"));
        String out = Files.readString(file);
        assertTrue(out.contains("# c"));
        assertTrue(out.contains("key=new"));
        assertTrue(out.contains("other = 1"));
    }

    @Test
    void rawFallbackEditsLines() throws Exception {
        Path file = dir.resolve("notes.txt");
        Files.writeString(file, "line1\nline2\n");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.RAW, doc.format());
        doc.save(edits("line-2", "changed"));
        assertEquals("line1\nchanged\n", Files.readString(file));
    }

    @Test
    void brokenJsonFallsBackToRaw() throws Exception {
        Path file = dir.resolve("broken.json");
        Files.writeString(file, "{not json\n");
        ConfigEditor.Document doc = ConfigEditor.read(file);
        assertEquals(ConfigEditor.Format.RAW, doc.format());
    }

    @Test
    void findsConfigFilesByModId() throws Exception {
        Path config = dir.resolve("config");
        Files.createDirectories(config.resolve("demo"));
        Files.writeString(config.resolve("demo.toml"), "a=1");
        Files.writeString(config.resolve("demo-extra.json"), "{}");
        Files.writeString(config.resolve("demo/sub.yml"), "a: 1");
        Files.writeString(config.resolve("other.toml"), "a=1");
        Files.writeString(config.resolve("demoo.toml"), "a=1");
        List<Path> found = ConfigEditor.findConfigFiles(dir, "demo");
        assertEquals(3, found.size());
        assertTrue(found.stream().anyMatch(p -> p.endsWith("demo.toml")));
        assertTrue(found.stream().anyMatch(p -> p.endsWith("demo-extra.json")));
        assertTrue(found.stream().anyMatch(p -> p.endsWith("sub.yml")));
    }
}
