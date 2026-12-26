package com.cutepzy.supermc.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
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
