package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModClassifierTest {
    @TempDir
    Path dir;

    @Test
    void fabricAndQuiltAreFabric() throws Exception {
        Path fabric = JarTestUtil.writeJar(dir, "fabric.jar", Map.of("fabric.mod.json", "{}"));
        assertEquals(LoaderType.FABRIC, ModClassifier.classify(fabric).loader());

        Path quilt = JarTestUtil.writeJar(dir, "quilt.jar", Map.of("quilt.mod.json", "{}"));
        ResultHolder.assertLoader(LoaderType.FABRIC, ModClassifier.classify(quilt));
    }

    @Test
    void quiltAndFabricTogetherStillFabric() throws Exception {
        Path both = JarTestUtil.writeJar(dir, "both.jar",
                Map.of("quilt.mod.json", "{}", "fabric.mod.json", "{}"));
        assertEquals(LoaderType.FABRIC, ModClassifier.classify(both).loader());
    }

    @Test
    void fmlTomlResolvedByContent() throws Exception {
        Path forge = JarTestUtil.writeJar(dir, "forge.jar", Map.of(
                "META-INF/mods.toml",
                "modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\n[[mods]]\nmodId=\"demo\"\n"));
        assertEquals(LoaderType.FORGE, ModClassifier.classify(forge).loader());

        Path neoByToml = JarTestUtil.writeJar(dir, "neo1.jar", Map.of(
                "META-INF/mods.toml",
                "modLoader=\"javafml\"\n[[mods]]\nmodId=\"demo\"\n[[dependencies.demo]]\nmodId=\"neoforge\"\n"));
        assertEquals(LoaderType.NEOFORGE, ModClassifier.classify(neoByToml).loader());

        Path neo = JarTestUtil.writeJar(dir, "neo2.jar", Map.of(
                "META-INF/neoforge.mods.toml",
                "[[mods]]\nmodId=\"demo\"\n"));
        assertEquals(LoaderType.NEOFORGE, ModClassifier.classify(neo).loader());
    }

    @Test
    void legacyInfoIsForge() throws Exception {
        Path legacy = JarTestUtil.writeJar(dir, "legacy.jar", Map.of(
                "mcmod.info", "[{\"modid\":\"old\",\"name\":\"Old\"}]"));
        assertEquals(LoaderType.FORGE, ModClassifier.classify(legacy).loader());
    }

    @Test
    void mixedMetadataIsMulti() throws Exception {
        Path mixed = JarTestUtil.writeJar(dir, "mixed.jar",
                Map.of("fabric.mod.json", "{}", "META-INF/mods.toml", "[[mods]]\nmodId=\"x\"\n"));
        var r = ModClassifier.classify(mixed);
        assertEquals(LoaderType.MULTI, r.loader());
        assertTrue(r.reason().contains("多加载器"));
        assertTrue(r.detected().contains(LoaderType.FABRIC));
        assertTrue(r.detected().contains(LoaderType.FORGE));
    }

    @Test
    void serviceFileWithoutModMetadataIsNeoForge() throws Exception {
        Path early = JarTestUtil.writeJar(dir, "earlywindow.jar", Map.of(
                "META-INF/services/net.neoforged.neoforgespi.earlywindow.GraphicsBootstrapper",
                "example.Bootstrapper\n"));
        var r = ModClassifier.classify(early);
        assertEquals(LoaderType.NEOFORGE, r.loader());
        assertTrue(r.reason().contains("services"));
        assertTrue(r.detected().contains(LoaderType.NEOFORGE));
    }

    @Test
    void multiLoaderWithNeoAndForgeMetadata() throws Exception {
        Path both = JarTestUtil.writeJar(dir, "bothfml.jar", Map.of(
                "META-INF/neoforge.mods.toml", "[[mods]]\nmodId=\"demo\"\n",
                "META-INF/mods.toml", "[[mods]]\nmodId=\"demo\"\n"));
        var r = ModClassifier.classify(both);
        assertEquals(LoaderType.MULTI, r.loader());
        assertTrue(r.detected().contains(LoaderType.NEOFORGE));
        assertTrue(r.detected().contains(LoaderType.FORGE));
    }

    @Test
    void noMetadataOrBrokenZipIsUnknown() throws Exception {
        Path empty = JarTestUtil.writeJar(dir, "empty.jar", Map.of("readme.txt", "hi"));
        var r = ModClassifier.classify(empty);
        assertEquals(LoaderType.UNKNOWN, r.loader());
        assertTrue(r.validZip());

        Path broken = dir.resolve("broken.jar");
        Files.writeString(broken, "this is not a zip");
        var br = ModClassifier.classify(broken);
        assertEquals(LoaderType.UNKNOWN, br.loader());
        assertFalse(br.validZip());
    }

    private static final class ResultHolder {
        static void assertLoader(LoaderType expected, ModClassifier.Result result) {
            assertEquals(expected, result.loader());
        }
    }
}
