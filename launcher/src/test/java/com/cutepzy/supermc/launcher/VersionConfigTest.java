package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.LoaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VersionConfigTest {
    @TempDir
    Path root;

    @Test
    void mavenPath() {
        assertEquals("net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar",
                VersionConfig.mavenPath("net.fabricmc:fabric-loader:0.20.1"));
        assertEquals("net/minecraftforge/forge/1.0/forge-1.0-universal.jar",
                VersionConfig.mavenPath("net.minecraftforge:forge:1.0:universal"));
        assertEquals("a/b/c/1.0/c-1.0.zip", VersionConfig.mavenPath("a.b:c:1.0@zip"));
    }

    @Test
    void resolvesInheritanceChain() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        Map<String, Object> base = LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main",
                List.of(LauncherFixture.library("com.example:vanilla:1.0", "com/example/vanilla/1.0/vanilla-1.0.jar", null)));
        base.put("arguments", LauncherFixture.args(List.of("-cp", "${classpath}", "-Dfoo=${version_name}"),
                List.of("--version", "${version_name}")));
        f.writeVersion("26.4.1", base);

        Map<String, Object> child = LauncherFixture.versionJson("fabric-loader-0.20.1-26.4.1", "26.4.1",
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1",
                        "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar", null)));
        child.put("arguments", LauncherFixture.args(List.of("-Dchild=1"), List.of("--fabric.test", "yes")));
        f.writeVersion("fabric-loader-0.20.1-26.4.1", child);

        VersionConfig top = VersionConfig.load(f.versions.resolve("fabric-loader-0.20.1-26.4.1")
                .resolve("fabric-loader-0.20.1-26.4.1.json"));
        VersionConfig.ResolvedVersion resolved = top.resolve(f.versions);
        assertEquals("fabric-loader-0.20.1-26.4.1", resolved.topId);
        assertEquals("26.4.1", resolved.baseVersion);
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", resolved.mainClass);
        assertEquals(2, resolved.libraries.size());
        assertTrue(resolved.libraries.containsKey("com.example:vanilla:1.0"));
        assertTrue(resolved.libraries.containsKey("net.fabricmc:fabric-loader:0.20.1"));
        assertTrue(resolved.jvmArgs.contains("-Dfoo=${version_name}"));
        assertTrue(resolved.jvmArgs.contains("-Dchild=1"));
        assertTrue(resolved.gameArgs.contains("--fabric.test"));

        VersionConfig.LoaderInfo info = resolved.loaderInfo();
        assertNotNull(info);
        assertEquals(LoaderType.FABRIC, info.loader());
        assertEquals("0.20.1", info.version());
    }

    @Test
    void detectsForgeAndNeoForgeLibraries() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        f.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main", List.of()));

        Map<String, Object> forge = LauncherFixture.versionJson("26.4.1-forge-68.0.1", "26.4.1",
                "cpw.mods.bootstraplauncher.BootstrapLauncher",
                List.of(LauncherFixture.library("net.minecraftforge:forge:68.0.1:universal", "x/y.jar", null)));
        f.writeVersion("26.4.1-forge-68.0.1", forge);
        VersionConfig.ResolvedVersion fr = VersionConfig.load(
                f.versions.resolve("26.4.1-forge-68.0.1/26.4.1-forge-68.0.1.json")).resolve(f.versions);
        assertEquals(LoaderType.FORGE, fr.loaderInfo().loader());
        assertEquals("68.0.1", fr.loaderInfo().version());

        Map<String, Object> neo = LauncherFixture.versionJson("26.4.1-neoforge-26.4.1.5-beta", "26.4.1",
                "cpw.mods.bootstraplauncher.BootstrapLauncher",
                List.of(LauncherFixture.library("net.neoforged:neoforge:26.4.1.5-beta:universal", "x/y.jar", null)));
        f.writeVersion("26.4.1-neoforge-26.4.1.5-beta", neo);
        VersionConfig.ResolvedVersion nr = VersionConfig.load(
                f.versions.resolve("26.4.1-neoforge-26.4.1.5-beta/26.4.1-neoforge-26.4.1.5-beta.json")).resolve(f.versions);
        assertEquals(LoaderType.NEOFORGE, nr.loaderInfo().loader());
        assertEquals("26.4.1.5-beta", nr.loaderInfo().version());
    }

    @Test
    void vanillaHasNoLoaderInfo() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        f.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main", List.of()));
        VersionConfig.ResolvedVersion r = VersionConfig.load(f.versions.resolve("26.4.1/26.4.1.json")).resolve(f.versions);
        assertNull(r.loaderInfo());
    }

    @Test
    void rootModpackVersionInfersMcVersionFromPatches() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        // FCL / PCL 导出的自包含 root 版本：无 inheritsFrom，顶层为合并后的完整配置，patches 中带 game/fabric
        Map<String, Object> gamePatch = new LinkedHashMap<>();
        gamePatch.put("id", "game");
        gamePatch.put("version", "26.4");
        gamePatch.put("mainClass", "net.minecraft.client.main.Main");
        Map<String, Object> fabricPatch = new LinkedHashMap<>();
        fabricPatch.put("id", "fabric");
        fabricPatch.put("version", "0.20.1");

        String id = "[26.4] Rapid Optimization";
        Map<String, Object> v = LauncherFixture.versionJson(id, null,
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1",
                        "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar", null)));
        v.put("jar", id);
        v.put("root", true);
        v.put("patches", List.of(gamePatch, fabricPatch));
        f.writeVersion(id, v);
        f.addVersionJar(id, "client");

        VersionConfig.ResolvedVersion r = VersionConfig.load(f.versions.resolve(id).resolve(id + ".json"))
                .resolve(f.versions);
        assertEquals(id, r.baseVersion);
        assertEquals(id, r.topId);
        assertEquals("26.4", r.mcVersion);
        assertEquals(id, r.jarId);
        assertEquals(f.versions.resolve(id).resolve(id + ".jar"), r.baseClientJar());
        VersionConfig.LoaderInfo info = r.loaderInfo();
        assertNotNull(info);
        assertEquals(LoaderType.FABRIC, info.loader());
        assertEquals("0.20.1", info.version());
    }

    @Test
    void jarFieldOverridesBaseClientJar() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String baseId = "26.4";
        f.writeVersion(baseId, LauncherFixture.versionJson(baseId, null, "net.minecraft.client.main.Main", List.of()));
        f.writeVersion("other", LauncherFixture.versionJson("other", null, "net.minecraft.client.main.Main", List.of()));
        f.addVersionJar("other", "client-other");

        Map<String, Object> child = LauncherFixture.versionJson("child", baseId, null, List.of());
        child.put("jar", "other");
        f.writeVersion("child", child);
        VersionConfig.ResolvedVersion r = VersionConfig.load(f.versions.resolve("child/child.json")).resolve(f.versions);
        assertEquals("other", r.jarId);
        assertEquals(f.versions.resolve("other").resolve("other.jar"), r.baseClientJar());
        assertEquals("26.4", r.mcVersion);
    }

    @Test
    void missingParentThrows() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        f.writeVersion("child", LauncherFixture.versionJson("child", "missing-parent", null, List.of()));
        VersionConfig c = VersionConfig.load(f.versions.resolve("child/child.json"));
        assertThrows(IllegalStateException.class, () -> c.resolve(f.versions));
    }
}
