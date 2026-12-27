package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class LoaderDetectorTest {
    @TempDir
    Path root;

    private LauncherFixture baseFixture() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String sha = f.addLibrary("com/example/vanilla/1.0/vanilla-1.0.jar", "vanilla");
        Map<String, Object> base = LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main",
                List.of(LauncherFixture.library("com.example:vanilla:1.0", "com/example/vanilla/1.0/vanilla-1.0.jar", sha)));
        base.put("arguments", LauncherFixture.args(List.of("-cp", "${classpath}"), List.of("--version", "${version_name}")));
        f.writeVersion("26.4.1", base);
        f.addVersionJar("26.4.1", "client");
        return f;
    }

    private void addFabric(LauncherFixture f, String loaderVersion) throws Exception {
        String id = "fabric-loader-" + loaderVersion + "-26.4.1";
        String sha = f.addLibrary("net/fabricmc/fabric-loader/" + loaderVersion + "/fabric-loader-" + loaderVersion + ".jar",
                "fabric-" + loaderVersion);
        Map<String, Object> v = LauncherFixture.versionJson(id, "26.4.1",
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:" + loaderVersion,
                        "net/fabricmc/fabric-loader/" + loaderVersion + "/fabric-loader-" + loaderVersion + ".jar", sha)));
        f.writeVersion(id, v);
    }

    private void addForge(LauncherFixture f, String version, String sha) throws Exception {
        String id = "26.4.1-forge-" + version;
        Map<String, Object> v = LauncherFixture.versionJson(id, "26.4.1",
                "cpw.mods.bootstraplauncher.BootstrapLauncher",
                List.of(LauncherFixture.library("net.minecraftforge:forge:" + version + ":universal",
                        "net/minecraftforge/forge/" + version + "/forge-" + version + "-universal.jar", sha)));
        f.writeVersion(id, v);
    }

    private void writeProfiles(LauncherFixture f, String... lastVersionIds) throws Exception {
        Map<String, Object> profiles = new LinkedHashMap<>();
        int i = 0;
        for (String id : lastVersionIds) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("lastVersionId", id);
            profiles.put("p" + (i++), p);
        }
        Map<String, Object> rootObj = new LinkedHashMap<>();
        rootObj.put("profiles", profiles);
        Files.writeString(f.root.resolve("launcher_profiles.json"), MiniJson.stringify(rootObj));
    }

    @Test
    void profilePreferredThenNewest() throws Exception {
        LauncherFixture f = baseFixture();
        addFabric(f, "0.20.1");
        addFabric(f, "0.20.2");
        LauncherLocator.Context ctx = LauncherLocator.locate(f.gameDir);

        Optional<LoaderDetector.DetectedLoader> newest = LoaderDetector.detect(ctx, "26.4.1", s -> { });
        assertTrue(newest.isPresent());
        assertEquals("fabric-loader-0.20.2-26.4.1", newest.get().versionId());
        assertEquals(LoaderType.FABRIC, newest.get().loader());
        assertEquals("0.20.2", newest.get().loaderVersion());
        assertTrue(newest.get().launchable());

        writeProfiles(f, "fabric-loader-0.20.1-26.4.1");
        ctx = LauncherLocator.locate(f.gameDir);
        Optional<LoaderDetector.DetectedLoader> preferred = LoaderDetector.detect(ctx, "26.4.1", s -> { });
        assertTrue(preferred.isPresent());
        assertEquals("fabric-loader-0.20.1-26.4.1", preferred.get().versionId());
    }

    @Test
    void rejectsWrongShaMissingLibraryAndWrongMcVersion() throws Exception {
        LauncherFixture f = baseFixture();
        addForge(f, "68.0.1", "0000000000000000000000000000000000000000");
        LauncherLocator.Context ctx = LauncherLocator.locate(f.gameDir);
        List<String> logs = new ArrayList<>();
        assertTrue(LoaderDetector.detect(ctx, "26.4.1", logs::add).isEmpty());
        assertTrue(logs.stream().anyMatch(l -> l.contains("未通过严格校验")));

        // 库文件缺失
        LauncherFixture f2 = LauncherFixture.create(root.resolve("missing"));
        LauncherFixture f2base = f2;
        f2.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main", List.of()));
        f2.addVersionJar("26.4.1", "client");
        addForge(f2, "68.0.2", null);
        assertTrue(LoaderDetector.detect(LauncherLocator.locate(f2.gameDir), "26.4.1", s -> { }).isEmpty());

        // MC 版本不匹配：只有 26.4 的加载器候选，但当前实例是 26.4.1
        LauncherFixture f3 = LauncherFixture.create(root.resolve("wrongmc"));
        f3.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main", List.of()));
        f3.writeVersion("26.4", LauncherFixture.versionJson("26.4", null, "net.minecraft.client.main.Main", List.of()));
        f3.addVersionJar("26.4", "client");
        String path = "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar";
        f3.addLibrary(path, "fabric");
        f3.writeVersion("fabric-loader-0.20.1-26.4", LauncherFixture.versionJson("fabric-loader-0.20.1-26.4", "26.4",
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1", path, null))));
        assertTrue(LoaderDetector.detect(LauncherLocator.locate(f3.gameDir), "26.4.1", s -> { }).isEmpty());
    }

    @Test
    void validForgeIsDetected() throws Exception {
        LauncherFixture f = baseFixture();
        String sha = f.addLibrary("net/minecraftforge/forge/68.0.1/forge-68.0.1-universal.jar", "forge");
        addForge(f, "68.0.1", sha);
        Optional<LoaderDetector.DetectedLoader> d = LoaderDetector.detect(LauncherLocator.locate(f.gameDir), "26.4.1", s -> { });
        assertTrue(d.isPresent());
        assertEquals(LoaderType.FORGE, d.get().loader());
        assertEquals("68.0.1", d.get().loaderVersion());
        assertTrue(d.get().launchable());
    }

    @Test
    void detectsRootModpackVersionWithoutVanillaBaseDirectory() throws Exception {
        // 模拟 FCL 实例：没有 versions/26.4，只有一个自包含 root 整合包版本（带 patches）
        LauncherFixture f = LauncherFixture.create(root);
        String id = "[26.4] Rapid Optimization";
        String fabricPath = "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar";
        String fabricSha = f.addLibrary(fabricPath, "fabric-loader");
        f.addVersionJar(id, "client-jar");

        Map<String, Object> gamePatch = new LinkedHashMap<>();
        gamePatch.put("id", "game");
        gamePatch.put("version", "26.4");
        gamePatch.put("mainClass", "net.minecraft.client.main.Main");
        Map<String, Object> fabricPatch = new LinkedHashMap<>();
        fabricPatch.put("id", "fabric");
        fabricPatch.put("version", "0.20.1");
        fabricPatch.put("mainClass", "net.fabricmc.loader.impl.launch.knot.KnotClient");

        Map<String, Object> v = LauncherFixture.versionJson(id, null,
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1", fabricPath, fabricSha)));
        v.put("jar", id);
        v.put("root", true);
        v.put("patches", List.of(gamePatch, fabricPatch));
        f.writeVersion(id, v);

        LauncherLocator.Context ctx = LauncherLocator.locate(f.gameDir);
        Optional<LoaderDetector.DetectedLoader> d = LoaderDetector.detect(ctx, "26.4", s -> { });
        assertTrue(d.isPresent());
        assertEquals(LoaderType.FABRIC, d.get().loader());
        assertEquals("0.20.1", d.get().loaderVersion());
        assertEquals("26.4", d.get().mcVersion());
        assertEquals(id, d.get().versionId());
        assertTrue(d.get().launchable());
        assertEquals(f.versions.resolve(id).resolve(id + ".json"), d.get().versionJson());

        // 当前实例是 26.4.1 时不应误用 26.4 的 root 整合包版本
        assertTrue(LoaderDetector.detect(ctx, "26.4.1", s -> { }).isEmpty());
    }

    @Test
    void fclModeAllowsLwjglFilteredByFcl() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String id = "[26.4] Rapid Optimization";
        String fabricPath = "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar";
        String fabricSha = f.addLibrary(fabricPath, "fabric-loader");
        f.addVersionJar(id, "client-jar");
        Map<String, Object> gamePatch = new LinkedHashMap<>();
        gamePatch.put("id", "game");
        gamePatch.put("version", "26.4");
        Map<String, Object> v = LauncherFixture.versionJson(id, null,
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1", fabricPath, fabricSha),
                        LauncherFixture.library("org.lwjgl:lwjgl:3.4.3-mojang",
                                "org/lwjgl/lwjgl/3.4.3-mojang/lwjgl-3.4.3-mojang.jar", null)));
        v.put("jar", id);
        v.put("patches", List.of(gamePatch));
        f.writeVersion(id, v);

        LauncherLocator.Context ctx = LauncherLocator.locate(f.gameDir);
        // 普通启动器：lwjgl 库必须真实存在
        List<String> logs = new ArrayList<>();
        assertTrue(LoaderDetector.detect(ctx, "26.4", logs::add, false).isEmpty());
        assertTrue(logs.stream().anyMatch(l -> l.contains("缺少原版库 org.lwjgl:lwjgl")));
        // FCL 会过滤 org.lwjgl 并改用自带 LWJGL，库目录中没有官方 lwjgl 属正常
        Optional<LoaderDetector.DetectedLoader> d = LoaderDetector.detect(ctx, "26.4", s -> { }, true);
        assertTrue(d.isPresent());
        assertEquals(LoaderType.FABRIC, d.get().loader());
        assertEquals("0.20.1", d.get().loaderVersion());
        assertEquals("26.4", d.get().mcVersion());
    }

    @Test
    void fclModeAllowsPlatformNativeClassifiersMissing() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String id = "[26.4] Rapid Optimization";
        String fabricPath = "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar";
        String fabricSha = f.addLibrary(fabricPath, "fabric-loader");
        f.addVersionJar(id, "client-jar");
        Map<String, Object> gamePatch = new LinkedHashMap<>();
        gamePatch.put("id", "game");
        gamePatch.put("version", "26.4");
        Map<String, Object> v = LauncherFixture.versionJson(id, null,
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1", fabricPath, fabricSha),
                        LauncherFixture.library("io.netty:netty-transport-native-epoll:4.2.19.Final:linux-aarch_64",
                                "io/netty/netty-transport-native-epoll/4.2.19.Final/netty-transport-native-epoll-4.2.19.Final-linux-aarch_64.jar", null),
                        LauncherFixture.library("com.mojang:jtracy:1.14.42:natives-linux",
                                "com/mojang/jtracy/1.14.42/jtracy-1.14.42-natives-linux.jar", null)));
        v.put("jar", id);
        v.put("patches", List.of(gamePatch));
        f.writeVersion(id, v);

        LauncherLocator.Context ctx = LauncherLocator.locate(f.gameDir);
        List<String> logs = new ArrayList<>();
        assertTrue(LoaderDetector.detect(ctx, "26.4", logs::add, false).isEmpty());
        assertTrue(logs.stream().anyMatch(l -> l.contains("缺少原版库 io.netty:netty-transport-native-epoll")));
        // FCL 不提供平台原生分类器库（Android 上 Netty 回退 NIO），FCL 模式下应放行
        Optional<LoaderDetector.DetectedLoader> d = LoaderDetector.detect(ctx, "26.4", s -> { }, true);
        assertTrue(d.isPresent());
        assertEquals(LoaderType.FABRIC, d.get().loader());
    }

    @Test
    void prismMmcPackDetection() throws Exception {
        Path prismRoot = root.resolve("prism");
        Path instance = prismRoot.resolve("instances").resolve("myinst");
        Path gameDir = instance.resolve("minecraft");
        Files.createDirectories(gameDir);
        Files.createDirectories(prismRoot.resolve("libraries/net/fabricmc/fabric-loader/0.20.1"));
        Files.writeString(prismRoot.resolve("libraries/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar"), "x");
        Map<String, Object> mc = new LinkedHashMap<>();
        mc.put("uid", "net.minecraft");
        mc.put("version", "26.4.1");
        Map<String, Object> fl = new LinkedHashMap<>();
        fl.put("uid", "net.fabricmc.fabric-loader");
        fl.put("version", "0.20.1");
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("components", List.of(mc, fl));
        Files.writeString(instance.resolve("mmc-pack.json"), MiniJson.stringify(pack));

        LauncherLocator.Context ctx = LauncherLocator.locate(gameDir);
        assertEquals(instance, ctx.prismInstanceDir);
        assertEquals(prismRoot, ctx.prismRoot);
        Optional<LoaderDetector.DetectedLoader> d = LoaderDetector.detect(ctx, "26.4.1", s -> { });
        assertTrue(d.isPresent());
        assertEquals(LoaderType.FABRIC, d.get().loader());
        assertEquals("0.20.1", d.get().loaderVersion());
        assertFalse(d.get().launchable());
    }

    @Test
    void isolatedVersionDirectoryFindsLauncherRoot() throws Exception {
        LauncherFixture f = baseFixture();
        Path mcDir = root.resolve(".minecraft");
        LauncherFixture g = LauncherFixture.create(mcDir);
        String sha = g.addLibrary("com/example/vanilla/1.0/vanilla-1.0.jar", "vanilla");
        g.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main",
                List.of(LauncherFixture.library("com.example:vanilla:1.0", "com/example/vanilla/1.0/vanilla-1.0.jar", sha))));
        writeProfiles(g, "26.4.1");
        Path isolatedGameDir = mcDir.resolve("versions").resolve("26.4.1");
        Files.createDirectories(isolatedGameDir);
        LauncherLocator.Context ctx = LauncherLocator.locate(isolatedGameDir);
        assertEquals(mcDir, ctx.launcherRoot);
        assertTrue(ctx.versionsDirs.contains(mcDir.resolve("versions")));
        assertTrue(ctx.librariesDirs.contains(mcDir.resolve("libraries")));
        assertTrue(ctx.profilesFiles.contains(mcDir.resolve("launcher_profiles.json")));
    }

    @Test
    void versionComparison() {
        assertTrue(LoaderDetector.compareVersionIds("fabric-loader-0.20.2-26.4.1", "fabric-loader-0.20.1-26.4.1") > 0);
        assertTrue(LoaderDetector.compareVersionIds("26.4.1-neoforge-26.4.1.5-beta", "26.4.1-neoforge-26.4.1.10-beta") < 0);
        assertEquals(0, LoaderDetector.compareVersionIds("26.4.1", "26.4.1"));
    }
}
