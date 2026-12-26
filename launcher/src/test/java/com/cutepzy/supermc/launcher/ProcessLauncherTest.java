package com.cutepzy.supermc.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProcessLauncherTest {
    @TempDir
    Path root;

    private VersionConfig.ResolvedVersion buildTarget(LauncherFixture f) throws Exception {
        String vanillaSha = f.addLibrary("com/example/vanilla/1.0/vanilla-1.0.jar", "vanilla");
        String fabricSha = f.addLibrary("net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar", "fabric");
        f.addVersionJar("26.4.1", "client");

        Map<String, Object> base = LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main",
                List.of(LauncherFixture.library("com.example:vanilla:1.0",
                        "com/example/vanilla/1.0/vanilla-1.0.jar", vanillaSha)));
        base.put("arguments", LauncherFixture.args(
                List.of("-Djava.library.path=${natives_directory}", "-cp", "${classpath}", "-Dfoo=${version_name}"),
                List.of("--version", "${version_name}", "--gameDir", "${game_directory}")));
        f.writeVersion("26.4.1", base);

        Map<String, Object> child = LauncherFixture.versionJson("fabric-loader-0.20.1-26.4.1", "26.4.1",
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1",
                        "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar", fabricSha)));
        child.put("arguments", LauncherFixture.args(List.of("-Dchild=1"), List.of("--fabric.test", "yes")));
        f.writeVersion("fabric-loader-0.20.1-26.4.1", child);

        VersionConfig top = VersionConfig.load(f.versions.resolve("fabric-loader-0.20.1-26.4.1")
                .resolve("fabric-loader-0.20.1-26.4.1.json"));
        return top.resolve(f.versions);
    }

    @Test
    void buildsDelegatedCommand() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        VersionConfig.ResolvedVersion target = buildTarget(f);
        Path agent = root.resolve("supermc-agent.jar");
        Files.writeString(agent, "agent");
        List<String> original = List.of("--username", "Steve", "--version", "SuperMCLoader-26.4.1",
                "--gameDir", f.gameDir.toString());

        List<String> cmd = ProcessLauncher.buildCommand(target, List.of(f.libraries), f.gameDir, original,
                agent, "Fabric 0.20.1", s -> { });
        String joined = String.join("\n", cmd);

        assertTrue(cmd.get(0).endsWith("java") || cmd.get(0).endsWith("java.exe"));
        assertTrue(cmd.contains("-javaagent:" + agent.toAbsolutePath()));
        assertTrue(cmd.contains("-Dsupermc.gameDir=" + f.gameDir.toAbsolutePath()));
        assertTrue(cmd.contains("-Dsupermc.mcVersion=26.4.1"));
        assertTrue(cmd.contains("-Dsupermc.loader=Fabric 0.20.1"));
        assertTrue(cmd.contains("-Dchild=1"));
        assertTrue(cmd.contains("-Dfoo=fabric-loader-0.20.1-26.4.1"));
        assertFalse(joined.contains("${classpath}"));
        assertFalse(joined.contains("${natives_directory}"));

        int cpIndex = cmd.indexOf("-cp");
        assertTrue(cpIndex > 0);
        String cp = cmd.get(cpIndex + 1);
        assertTrue(cp.contains("vanilla-1.0.jar"));
        assertTrue(cp.contains("fabric-loader-0.20.1.jar"));
        assertTrue(cp.contains("26.4.1.jar"));
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", cmd.get(cpIndex + 2));

        int versionIndex = cmd.indexOf("--version");
        assertEquals("fabric-loader-0.20.1-26.4.1", cmd.get(versionIndex + 1));
        assertFalse(cmd.contains("SuperMCLoader-26.4.1"));
        int fabricTest = cmd.indexOf("--fabric.test");
        assertTrue(fabricTest > 0);
        assertEquals("yes", cmd.get(fabricTest + 1));
    }

    @Test
    void fclCompatKeepsFclRuntimeAndMioWrapper() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String id = "[26.4] Rapid Optimization";
        String fabricPath = "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar";
        String lwjglPath = "org/lwjgl/lwjgl/3.4.3-mojang/lwjgl-3.4.3-mojang.jar";
        f.addLibrary(fabricPath, "fabric");
        f.addLibrary(lwjglPath, "official-lwjgl-should-be-skipped");
        f.addVersionJar(id, "client");
        Map<String, Object> gamePatch = new LinkedHashMap<>();
        gamePatch.put("id", "game");
        gamePatch.put("version", "26.4");
        Map<String, Object> fabricPatch = new LinkedHashMap<>();
        fabricPatch.put("id", "fabric");
        fabricPatch.put("version", "0.20.1");
        Map<String, Object> v = LauncherFixture.versionJson(id, null,
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                List.of(LauncherFixture.library("net.fabricmc:fabric-loader:0.20.1", fabricPath, null),
                        LauncherFixture.library("org.lwjgl:lwjgl:3.4.3-mojang", lwjglPath, null)));
        v.put("jar", id);
        v.put("patches", List.of(gamePatch, fabricPatch));
        f.writeVersion(id, v);
        VersionConfig.ResolvedVersion target = VersionConfig.load(f.versions.resolve(id).resolve(id + ".json"))
                .resolve(f.versions);

        Path fclRuntime = root.resolve("fcl-runtime");
        Path fclLwjgl = fclRuntime.resolve("lwjgl/lwjgl.jar");
        Path mioWrapper = fclRuntime.resolve("MioLaunchWrapper.jar");
        Path parentExtra = fclRuntime.resolve("parent-extra.jar");
        for (Path p : List.of(fclLwjgl, mioWrapper, parentExtra)) {
            Files.createDirectories(p.getParent());
            Files.writeString(p, "x");
        }
        String oldClasspath = System.getProperty("java.class.path", "");
        try {
            System.setProperty("java.class.path",
                    String.join(java.io.File.pathSeparator, fclLwjgl.toString(), mioWrapper.toString(),
                            parentExtra.toString()));
            List<String> cmd = ProcessLauncher.buildCommand(target, List.of(f.libraries), f.gameDir,
                    List.of("--version", "SuperMCLoader-26.4", "--gameDir", f.gameDir.toString()),
                    null, "Fabric 0.20.1", s -> { }, true);

            int cpIndex = cmd.indexOf("-cp");
            String cp = cmd.get(cpIndex + 1);
            int fclLwjglPos = cp.indexOf(fclLwjgl.toString());
            int fabricPos = cp.indexOf("fabric-loader-0.20.1.jar");
            int mioPos = cp.indexOf(mioWrapper.toString());
            assertTrue(fclLwjglPos >= 0);
            assertTrue(fclLwjglPos < fabricPos, "FCL 自带 LWJGL 应排在加载器库之前");
            assertTrue(cp.contains(id + ".jar"));
            assertTrue(cp.contains(parentExtra.toString()));
            assertTrue(mioPos >= 0);
            assertFalse(cp.contains("lwjgl-3.4.3-mojang.jar"), "FCL 模式下应跳过版本 json 的 org.lwjgl 官方库");

            // mio.Wrapper 包装主类：mio.Wrapper → 目标 mainClass
            assertEquals("mio.Wrapper", cmd.get(cpIndex + 2));
            assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", cmd.get(cpIndex + 3));
            assertTrue(cmd.contains("-Dminecraft.client.jar="
                    + f.versions.resolve(id).resolve(id + ".jar").toAbsolutePath()));
            assertTrue(cmd.contains("-Dsupermc.mcVersion=26.4"));
        } finally {
            System.setProperty("java.class.path", oldClasspath);
        }
    }

    @Test
    void parentJvmArgsAreFilteredAndInherited() {
        Path targetJar = root.resolve("target.jar");
        List<String> out = new ArrayList<>();
        ProcessLauncher.appendParentJvmArgs(out, List.of(
                "-Xmx2G",
                "-Xms256m",
                "-Dos.name=Linux",
                "-Dorg.lwjgl.librarypath=/fcl/lwjgl/natives",
                "-Dsupermc.gameDir=/old",
                "-Dminecraft.client.jar=/old.jar",
                "-Djava.library.path=/old/lib",
                "--add-exports", "com.cutepzy.supermc.launcher/com.cutepzy.supermc.launcher=ALL-UNNAMED",
                "--add-opens", "java.base/java.lang=ALL-UNNAMED",
                "-javaagent:/fcl/cacio-agent.jar",
                "-javaagent:/libs/supermc-agent-1.0.0.jar",
                "-cp", "/old/classpath",
                "-Dlog4j.configurationFile=/fcl/log4j2.xml"
        ), targetJar);

        assertTrue(out.contains("-Dos.name=Linux"));
        assertTrue(out.contains("-Dorg.lwjgl.librarypath=/fcl/lwjgl/natives"));
        assertTrue(out.contains("-Dlog4j.configurationFile=/fcl/log4j2.xml"));
        assertTrue(out.contains("--add-opens"));
        assertTrue(out.contains("java.base/java.lang=ALL-UNNAMED"));
        assertTrue(out.contains("-javaagent:/fcl/cacio-agent.jar"));
        assertTrue(out.contains("-Dminecraft.client.jar=" + targetJar.toAbsolutePath()));
        assertFalse(out.contains("-Xmx2G"));
        assertFalse(out.contains("-Xms256m"));
        assertFalse(out.contains("-Dsupermc.gameDir=/old"));
        assertFalse(out.contains("-Dminecraft.client.jar=/old.jar"));
        assertFalse(out.contains("-Djava.library.path=/old/lib"));
        assertFalse(out.contains("com.cutepzy.supermc.launcher/com.cutepzy.supermc.launcher=ALL-UNNAMED"));
        assertFalse(out.contains("-javaagent:/libs/supermc-agent-1.0.0.jar"));
        assertFalse(out.contains("-cp"));
        assertFalse(out.contains("/old/classpath"));
    }

    @Test
    void vanillaWithoutAgent() throws Exception {
        LauncherFixture f = LauncherFixture.create(root);
        String sha = f.addLibrary("com/example/vanilla/1.0/vanilla-1.0.jar", "vanilla");
        f.addVersionJar("26.4.1", "client");
        f.writeVersion("26.4.1", LauncherFixture.versionJson("26.4.1", null, "net.minecraft.client.main.Main",
                List.of(LauncherFixture.library("com.example:vanilla:1.0",
                        "com/example/vanilla/1.0/vanilla-1.0.jar", sha))));
        VersionConfig.ResolvedVersion target = VersionConfig.load(
                f.versions.resolve("26.4.1/26.4.1.json")).resolve(f.versions);

        List<String> cmd = ProcessLauncher.buildCommand(target, List.of(f.libraries), f.gameDir,
                List.of("--version", "SuperMCLoader-26.4.1", "--gameDir", f.gameDir.toString()),
                null, "Vanilla", s -> { });
        assertFalse(cmd.stream().anyMatch(s -> s.startsWith("-javaagent:")));
        assertTrue(cmd.contains("-Dsupermc.loader=Vanilla"));
        int cpIndex = cmd.indexOf("-cp");
        assertEquals("net.minecraft.client.main.Main", cmd.get(cpIndex + 2));
        assertEquals("26.4.1", cmd.get(cmd.indexOf("--version") + 1));
    }
}
