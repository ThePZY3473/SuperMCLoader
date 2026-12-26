package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** launcher 测试用的临时启动器目录构造器。 */
final class LauncherFixture {
    final Path root;
    final Path versions;
    final Path libraries;
    final Path gameDir;

    private LauncherFixture(Path root) {
        this.root = root;
        this.gameDir = root;
        this.versions = root.resolve("versions");
        this.libraries = root.resolve("libraries");
    }

    static LauncherFixture create(Path root) throws IOException {
        LauncherFixture f = new LauncherFixture(root);
        Files.createDirectories(f.versions);
        Files.createDirectories(f.libraries);
        return f;
    }

    String addLibrary(String relativePath, String content) throws IOException {
        Path p = libraries.resolve(relativePath);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        return HashUtil.sha1(p);
    }

    Path addVersionJar(String id, String content) throws IOException {
        Path p = versions.resolve(id).resolve(id + ".jar");
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        return p;
    }

    void writeVersion(String id, Map<String, Object> json) throws IOException {
        Path dir = versions.resolve(id);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(id + ".json"), MiniJson.stringify(json), StandardCharsets.UTF_8);
    }

    static Map<String, Object> library(String name, String path, String sha1) {
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("path", path);
        if (sha1 != null) {
            artifact.put("sha1", sha1);
        }
        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("artifact", artifact);
        Map<String, Object> lib = new LinkedHashMap<>();
        lib.put("name", name);
        lib.put("downloads", downloads);
        return lib;
    }

    static Map<String, Object> versionJson(String id, String inheritsFrom, String mainClass,
                                           List<Map<String, Object>> libs) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        if (inheritsFrom != null) {
            m.put("inheritsFrom", inheritsFrom);
        }
        m.put("type", "release");
        if (mainClass != null) {
            m.put("mainClass", mainClass);
        }
        List<Object> list = new ArrayList<>();
        list.addAll(libs);
        m.put("libraries", list);
        return m;
    }

    static Map<String, Object> args(List<String> jvm, List<String> game) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("jvm", new ArrayList<Object>(jvm));
        a.put("game", new ArrayList<Object>(game));
        return a;
    }
}
