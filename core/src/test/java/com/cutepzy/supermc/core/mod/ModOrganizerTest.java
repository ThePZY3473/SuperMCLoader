package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModOrganizerTest {
    @TempDir
    Path gameDir;

    private Path mods() {
        return gameDir.resolve("mods");
    }

    private Path make(String name, String marker) throws Exception {
        return JarTestUtil.writeJar(mods(), name, Map.of(
                "fabric.mod.json", "{\"id\":\"" + marker + "\"}"));
    }

    @Test
    void collectRestoreAndStateTransitions() throws Exception {
        Path fabric = JarTestUtil.writeJar(mods(), "fabric.jar", Map.of("fabric.mod.json", "{\"id\":\"f\"}"));
        JarTestUtil.writeJar(mods(), "forge.jar", Map.of(
                "META-INF/mods.toml", "[[mods]]\nmodId=\"fg\"\n"));
        JarTestUtil.writeJar(mods(), "mixed.jar", Map.of(
                "fabric.mod.json", "{\"id\":\"m\"}", "mcmod.info", "[]"));
        JarTestUtil.writeJar(mods(), "unknown.jar", Map.of("readme.txt", "x"));

        ModOrganizer.Report first = ModOrganizer.prepare(gameDir, Set.of(LoaderType.FABRIC), "26.4.1");
        assertTrue(Files.isRegularFile(mods().resolve("fabric.jar")));
        assertTrue(Files.isRegularFile(fabric));
        assertFalse(Files.exists(mods().resolve("Fabric/fabric.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Forge/forge.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Unknown/mixed.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Unknown/unknown.jar.supermod")));
        assertTrue(Files.isRegularFile(ModOrganizer.stateFile(gameDir)));
        String state = Files.readString(ModOrganizer.stateFile(gameDir));
        assertTrue(state.contains("\"Fabric\": \"\""));
        assertTrue(state.contains("26.4.1"));
        assertTrue(first.transitions().stream().anyMatch(t -> t.contains("Fabric")));

        // 换 Forge：fabric.jar 收纳，forge.jar 还原
        ModOrganizer.Report second = ModOrganizer.prepare(gameDir, Set.of(LoaderType.FORGE), "26.4.1");
        assertTrue(Files.isRegularFile(mods().resolve("forge.jar")));
        assertFalse(Files.exists(mods().resolve("Forge/forge.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Fabric/fabric.jar.supermod")));
        assertTrue(second.transitions().stream().anyMatch(t -> t.startsWith("移除 Fabric")));
        assertTrue(second.transitions().stream().anyMatch(t -> t.startsWith("新增 Forge")));

        // 删除加载器（原版启动）：不还原任何模组
        ModOrganizer.prepare(gameDir, Set.of(), "26.4.1");
        assertFalse(Files.exists(mods().resolve("forge.jar")));
        assertFalse(Files.exists(mods().resolve("fabric.jar")));
        assertTrue(Files.isRegularFile(mods().resolve("Forge/forge.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Fabric/fabric.jar.supermod")));
    }

    @Test
    void sameContentIsDeduplicated() throws Exception {
        byte[] same = "same".getBytes();
        JarTestUtil.writeJar(mods().resolve("Fabric"), "dup.jar.supermod",
                Map.of("fabric.mod.json", "{\"id\":\"dup\"}"));
        JarTestUtil.writeJar(mods(), "dup.jar", Map.of("fabric.mod.json", "{\"id\":\"dup\"}"));
        ModOrganizer.Report report = ModOrganizer.prepare(gameDir, Set.of(), "26.4.1");
        assertTrue(Files.isRegularFile(mods().resolve("Fabric/dup.jar.supermod")));
        assertFalse(Files.exists(mods().resolve("Fabric/dup.conflict-1.jar.supermod")));
        assertTrue(report.logs().stream().anyMatch(l -> l.contains("去重")));
    }

    @Test
    void differentContentIsRenamedOnConflict() throws Exception {
        JarTestUtil.writeJar(mods().resolve("Forge"), "forge.jar.supermod",
                Map.of("META-INF/mods.toml", "[[mods]]\nmodId=\"a\"\n"));
        JarTestUtil.writeJar(mods(), "forge.jar",
                Map.of("META-INF/mods.toml", "[[mods]]\nmodId=\"b\"\nversion=\"2\"\n"));
        ModOrganizer.Report report = ModOrganizer.prepare(gameDir, Set.of(LoaderType.FORGE), "26.4.1");
        assertTrue(Files.isRegularFile(mods().resolve("forge.jar")));
        assertTrue(Files.isRegularFile(mods().resolve("forge.conflict-1.jar")));
        assertTrue(report.logs().stream().anyMatch(l -> l.contains("冲突")));
        assertEquals("foo.conflict-2.jar.supermod", ModOrganizer.conflictName("foo.jar.supermod", 2));
    }

    @Test
    void misplacedSubdirectoryIsCorrected() throws Exception {
        JarTestUtil.writeJar(mods().resolve("Forge"), "fabric.jar.supermod",
                Map.of("fabric.mod.json", "{\"id\":\"f\"}"));
        ModOrganizer.prepare(gameDir, Set.of(), "26.4.1");
        assertFalse(Files.exists(mods().resolve("Forge/fabric.jar.supermod")));
        assertTrue(Files.isRegularFile(mods().resolve("Fabric/fabric.jar.supermod")));
    }
}
