package com.cutepzy.supermc.setup;

import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SetupMainTest {
    @TempDir
    Path root;

    private record Fixture(Path gameDir, Path versions, Path libraries, Path launcherJar, Path agentJar) {
    }

    private Fixture fixture() throws Exception {
        Path gameDir = root.resolve(".minecraft");
        Path versions = gameDir.resolve("versions");
        Path libraries = gameDir.resolve("libraries");
        Files.createDirectories(versions);
        Files.createDirectories(libraries);
        Path launcherJar = root.resolve("supermc-launcher-1.0.0.jar");
        Path agentJar = root.resolve("supermc-agent-1.0.0.jar");
        Files.writeString(launcherJar, "launcher-jar");
        Files.writeString(agentJar, "agent-jar");
        return new Fixture(gameDir, versions, libraries, launcherJar, agentJar);
    }

    private static Map<String, Object> lib(String name, String path) {
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("path", path);
        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("artifact", artifact);
        Map<String, Object> lib = new LinkedHashMap<>();
        lib.put("name", name);
        lib.put("downloads", downloads);
        return lib;
    }

    /** 构造 FCL/PCL 导出的 root 整合包版本（带 patches，无 inheritsFrom）及客户端 jar。 */
    private void addRootModpackVersion(Fixture f, String id, String mcVersion, String clientJarContent) throws Exception {
        Path vdir = f.versions.resolve(id);
        Files.createDirectories(vdir);
        Path jar = vdir.resolve(id + ".jar");
        Files.writeString(jar, clientJarContent);
        String jarSha1 = HashUtil.sha1(jar);

        Map<String, Object> client = new LinkedHashMap<>();
        client.put("sha1", jarSha1);
        client.put("size", Files.size(jar));
        client.put("url", "https://piston-data.mojang.com/v1/objects/" + jarSha1 + "/client.jar");
        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("client", client);

        Map<String, Object> vanillaPatch = new LinkedHashMap<>();
        vanillaPatch.put("id", "game");
        vanillaPatch.put("version", mcVersion);
        vanillaPatch.put("priority", 0);
        vanillaPatch.put("mainClass", "net.minecraft.client.main.Main");
        vanillaPatch.put("type", "release");
        vanillaPatch.put("time", "2026-12-08T17:55:40+08:00");
        vanillaPatch.put("releaseTime", "2026-12-08T17:55:40+08:00");
        vanillaPatch.put("downloads", downloads);
        vanillaPatch.put("libraries", new ArrayList<Object>(List.of(
                lib("com.example:vanilla:1.0", "com/example/vanilla/1.0/vanilla-1.0.jar"))));
        Map<String, Object> vanillaArgs = new LinkedHashMap<>();
        vanillaArgs.put("jvm", new ArrayList<Object>(List.of("-cp", "${classpath}")));
        vanillaArgs.put("game", new ArrayList<Object>(List.of("--version", "${version_name}")));
        vanillaPatch.put("arguments", vanillaArgs);

        Map<String, Object> fabricPatch = new LinkedHashMap<>();
        fabricPatch.put("id", "fabric");
        fabricPatch.put("version", "0.20.1");
        fabricPatch.put("priority", 30000);
        fabricPatch.put("mainClass", "net.fabricmc.loader.impl.launch.knot.KnotClient");
        fabricPatch.put("libraries", new ArrayList<Object>(List.of(
                lib("net.fabricmc:fabric-loader:0.20.1", "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar"))));

        Map<String, Object> rootJson = new LinkedHashMap<>();
        rootJson.put("id", id);
        rootJson.put("jar", id);
        rootJson.put("root", true);
        rootJson.put("type", "release");
        rootJson.put("mainClass", "net.fabricmc.loader.impl.launch.knot.KnotClient");
        rootJson.put("libraries", new ArrayList<Object>(List.of(
                lib("com.example:vanilla:1.0", "com/example/vanilla/1.0/vanilla-1.0.jar"),
                lib("net.fabricmc:fabric-loader:0.20.1", "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar"))));
        rootJson.put("patches", new ArrayList<Object>(List.of(vanillaPatch, fabricPatch)));
        Files.writeString(vdir.resolve(id + ".json"), MiniJson.stringify(rootJson, true), StandardCharsets.UTF_8);
    }

    private int runSetup(Fixture f, String mcVersion) throws Exception {
        return SetupMain.run(new String[]{
                "--game-dir", f.gameDir.toString(),
                "--mc-version", mcVersion,
                "--launcher-jar", f.launcherJar.toString(),
                "--agent-jar", f.agentJar.toString()
        });
    }

    @Test
    void completesBaseVersionFromRootModpackForFcl() throws Exception {
        Fixture f = fixture();
        addRootModpackVersion(f, "[26.4] Rapid Optimization", "26.4", "client-26.4-jar");

        assertEquals(0, runSetup(f, "26.4"));

        // 补全原版基础版本配置：来自 game patch，而非含 Fabric 的顶层
        Path baseJson = f.versions.resolve("26.4/26.4.json");
        assertTrue(Files.isRegularFile(baseJson));
        Map<String, Object> base = MiniJson.asMap(MiniJson.parse(Files.readString(baseJson, StandardCharsets.UTF_8)));
        assertEquals("26.4", MiniJson.str(base, "id", null));
        assertEquals("26.4", MiniJson.str(base, "jar", null));
        assertEquals("net.minecraft.client.main.Main", MiniJson.str(base, "mainClass", null));
        assertNull(base.get("patches"));
        assertNull(base.get("root"));
        assertNull(base.get("priority"));
        List<Object> libs = MiniJson.asList(base.get("libraries"));
        assertEquals(1, libs.size());
        assertEquals("com.example:vanilla:1.0", MiniJson.str(MiniJson.asMap(libs.get(0)), "name", null));
        assertEquals("2026-12-08T17:55:40+08:00", MiniJson.str(base, "releaseTime", null));

        // 客户端 jar 复用 root 整合包已有的官方客户端 jar
        Path baseJar = f.versions.resolve("26.4/26.4.jar");
        assertTrue(Files.isRegularFile(baseJar));
        assertEquals("client-26.4-jar", Files.readString(baseJar));

        // 入口是自包含 root+patches 版本：FCL 解析 root 版本时会忽略顶层、仅按 patches 合并
        Path entryJson = f.versions.resolve("SuperMCLoader-26.4/SuperMCLoader-26.4.json");
        assertTrue(Files.isRegularFile(entryJson));
        Map<String, Object> entry = MiniJson.asMap(MiniJson.parse(Files.readString(entryJson, StandardCharsets.UTF_8)));
        assertEquals("SuperMCLoader-26.4", MiniJson.str(entry, "id", null));
        assertNull(entry.get("inheritsFrom"));
        assertTrue(MiniJson.bool(entry, "root", false));
        assertEquals("26.4", MiniJson.str(entry, "jar", null));
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain", MiniJson.str(entry, "mainClass", null));
        assertEquals("2026-12-08T17:55:40+08:00", MiniJson.str(entry, "releaseTime", null));
        assertTrue(Files.isRegularFile(f.libraries.resolve("com/cutepzy/supermc/supermc-launcher-1.0.0.jar")));
        assertTrue(Files.isRegularFile(f.libraries.resolve("com/cutepzy/supermc/supermc-agent-1.0.0.jar")));

        // 按 FCL 的 resolve 语义（patches 按 priority 升序合并）检查最终主类、库与 JVM 参数
        Map<String, Object> resolved = simulateFclResolve(entry);
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain", MiniJson.str(resolved, "mainClass", null));
        assertTrue(libraryNames(resolved).contains("com.example:vanilla:1.0"));
        assertTrue(libraryNames(resolved).contains("net.fabricmc:fabric-loader:0.20.1"));
        assertTrue(libraryNames(resolved).contains("com.cutepzy.supermc:supermc-launcher:1.0.0"));
        List<Object> resolvedJvm = MiniJson.asList(MiniJson.obj(resolved, "arguments").get("jvm"));
        assertNotNull(resolvedJvm);
        assertTrue(resolvedJvm.stream().map(String::valueOf).anyMatch(s -> s.startsWith("-javaagent:")));
        assertTrue(resolvedJvm.contains("-Dsupermc.mcVersion=26.4"));
        assertTrue(resolvedJvm.contains("-cp"));

        // FCL 无法创建子 JVM，入口需通过 -javaagent 在启动早期挂载菜单 agent，并携带 SuperMC 系统属性
        Map<String, Object> arguments = MiniJson.obj(entry, "arguments");
        assertNotNull(arguments);
        List<Object> jvmArgs = MiniJson.asList(arguments.get("jvm"));
        assertNotNull(jvmArgs);
        String agentArg = jvmArgs.stream().map(String::valueOf).filter(s -> s.startsWith("-javaagent:")).findFirst().orElse("");
        assertTrue(agentArg.endsWith("supermc-agent-1.0.0.jar"));
        assertTrue(jvmArgs.contains("-Dsupermc.mcVersion=26.4"));
        assertTrue(jvmArgs.stream().map(String::valueOf).anyMatch(s -> s.startsWith("-Dsupermc.gameDir=")));
        // FCL 会丢弃 url 为空的 LibraryDownloadInfo，因此 artifact.url 必须非空
        Object launcherLibObj = MiniJson.asList(entry.get("libraries")).stream()
                .filter(o -> String.valueOf(MiniJson.str(MiniJson.asMap(o), "name", "")).contains("supermc-launcher"))
                .findFirst().orElse(null);
        assertNotNull(launcherLibObj);
        Map<String, Object> launcherLib = MiniJson.asMap(launcherLibObj);
        Map<String, Object> artifact = MiniJson.asMap(MiniJson.asMap(launcherLib.get("downloads")).get("artifact"));
        String url = MiniJson.str(artifact, "url", "");
        assertNotNull(url);
        assertFalse(url.isBlank());
    }

    /** 模拟 FCL Version.resolve：root 版本仅按 patches 的 priority 升序合并 mainClass、libraries 与 arguments。 */
    private static Map<String, Object> simulateFclResolve(Map<String, Object> entry) {
        List<Object> patches = new ArrayList<>(MiniJson.asList(entry.get("patches")));
        patches.sort((a, b) -> Long.compare(
                MiniJson.num(MiniJson.asMap(a), "priority", Long.MIN_VALUE),
                MiniJson.num(MiniJson.asMap(b), "priority", Long.MIN_VALUE)));
        String mainClass = null;
        List<Object> libs = new ArrayList<>();
        Map<String, Object> args = new LinkedHashMap<>();
        for (Object o : patches) {
            Map<String, Object> p = MiniJson.asMap(o);
            String mc = MiniJson.str(p, "mainClass", null);
            if (mc != null) {
                mainClass = mc;
            }
            List<Object> pl = MiniJson.asList(p.get("libraries"));
            if (pl != null) {
                libs.addAll(pl);
            }
            Map<String, Object> pa = MiniJson.obj(p, "arguments");
            if (pa != null) {
                for (String key : List.of("game", "jvm")) {
                    List<Object> extra = MiniJson.asList(pa.get(key));
                    if (extra == null) {
                        continue;
                    }
                    List<Object> cur = MiniJson.asList(args.get(key));
                    cur = cur == null ? new ArrayList<>() : new ArrayList<>(cur);
                    cur.addAll(extra);
                    args.put(key, cur);
                }
            }
        }
        Map<String, Object> resolved = new LinkedHashMap<>();
        resolved.put("mainClass", mainClass);
        resolved.put("libraries", libs);
        resolved.put("arguments", args);
        return resolved;
    }

    private static List<String> libraryNames(Map<String, Object> version) {
        List<String> names = new ArrayList<>();
        for (Object o : MiniJson.asList(version.get("libraries"))) {
            names.add(MiniJson.str(MiniJson.asMap(o), "name", ""));
        }
        return names;
    }

    @Test
    void keepsExistingBaseVersionUntouched() throws Exception {
        Fixture f = fixture();
        addRootModpackVersion(f, "[26.4] Rapid Optimization", "26.4", "modpack-client");
        Path vdir = f.versions.resolve("26.4");
        Files.createDirectories(vdir);
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("id", "26.4");
        existing.put("jar", "26.4");
        existing.put("type", "release");
        existing.put("mainClass", "net.minecraft.client.main.Main");
        existing.put("libraries", new ArrayList<Object>(List.of(lib("custom:vanilla:1", "custom/vanilla/1/vanilla-1.jar"))));
        Path baseJson = vdir.resolve("26.4.json");
        Files.writeString(baseJson, MiniJson.stringify(existing, true), StandardCharsets.UTF_8);
        Files.writeString(vdir.resolve("26.4.jar"), "existing-client");

        assertEquals(0, runSetup(f, "26.4"));

        Map<String, Object> after = MiniJson.asMap(MiniJson.parse(Files.readString(baseJson, StandardCharsets.UTF_8)));
        assertEquals("custom:vanilla:1", MiniJson.str(MiniJson.asMap(MiniJson.asList(after.get("libraries")).get(0)), "name", null));
        assertEquals("existing-client", Files.readString(vdir.resolve("26.4.jar")));
    }

    @Test
    void missingBaseWithoutRootModpackStillGeneratesEntry() throws Exception {
        Fixture f = fixture();

        assertEquals(0, runSetup(f, "26.4"));

        assertFalse(Files.exists(f.versions.resolve("26.4/26.4.json")));
        Path entryJson = f.versions.resolve("SuperMCLoader-26.4/SuperMCLoader-26.4.json");
        assertTrue(Files.isRegularFile(entryJson));
        Map<String, Object> entry = MiniJson.asMap(MiniJson.parse(Files.readString(entryJson, StandardCharsets.UTF_8)));
        assertNull(entry.get("inheritsFrom"));
        assertTrue(MiniJson.bool(entry, "root", false));
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain", MiniJson.str(entry, "mainClass", null));
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain",
                MiniJson.str(simulateFclResolve(entry), "mainClass", null));
    }

    @Test
    void inheritsStandardFabricLoaderVersion() throws Exception {
        Fixture f = fixture();
        Path baseDir = f.versions.resolve("26.4");
        Files.createDirectories(baseDir);
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("id", "26.4");
        base.put("jar", "26.4");
        base.put("mainClass", "net.minecraft.client.main.Main");
        base.put("libraries", new ArrayList<Object>());
        Files.writeString(baseDir.resolve("26.4.json"), MiniJson.stringify(base, true), StandardCharsets.UTF_8);
        Files.writeString(baseDir.resolve("26.4.jar"), "client");

        String fabricId = "fabric-loader-0.20.1-26.4";
        Path fabricDir = f.versions.resolve(fabricId);
        Files.createDirectories(fabricDir);
        Map<String, Object> fabric = new LinkedHashMap<>();
        fabric.put("id", fabricId);
        fabric.put("inheritsFrom", "26.4");
        fabric.put("jar", "26.4");
        fabric.put("mainClass", "net.fabricmc.loader.impl.launch.knot.KnotClient");
        fabric.put("libraries", new ArrayList<Object>(List.of(
                lib("net.fabricmc:fabric-loader:0.20.1", "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar"))));
        Files.writeString(fabricDir.resolve(fabricId + ".json"), MiniJson.stringify(fabric, true), StandardCharsets.UTF_8);

        assertEquals(0, runSetup(f, "26.4"));

        Map<String, Object> entry = MiniJson.asMap(MiniJson.parse(Files.readString(
                f.versions.resolve("SuperMCLoader-26.4/SuperMCLoader-26.4.json"), StandardCharsets.UTF_8)));
        assertNull(entry.get("inheritsFrom"));
        assertTrue(MiniJson.bool(entry, "root", false));
        assertEquals("26.4", MiniJson.str(entry, "jar", null));
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain", MiniJson.str(entry, "mainClass", null));
        // 标准加载器版本被打包进 patches，FCL 解析后 classpath 必须含 fabric-loader 与 supermc-launcher
        Map<String, Object> resolved = simulateFclResolve(entry);
        assertEquals("com.cutepzy.supermc.launcher.SuperMcMain", MiniJson.str(resolved, "mainClass", null));
        assertTrue(libraryNames(resolved).contains("net.fabricmc:fabric-loader:0.20.1"));
        assertTrue(libraryNames(resolved).contains("com.cutepzy.supermc:supermc-launcher:1.0.0"));
        assertTrue(libraryNames(entry).contains("net.fabricmc:fabric-loader:0.20.1"));
        assertTrue(libraryNames(entry).contains("com.cutepzy.supermc:supermc-launcher:1.0.0"));
    }
}
