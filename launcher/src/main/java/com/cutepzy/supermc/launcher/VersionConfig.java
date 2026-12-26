package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minecraft 启动器 versions/&lt;id&gt;/&lt;id&gt;.json 的解析结果，支持 inheritsFrom 继承链合并。
 */
public final class VersionConfig {
    public record Library(String name, String path, String sha1, String url, List<Map<String, Object>> rules) {
    }

    public record LoaderInfo(LoaderType loader, String version) {
    }

    public final Path jsonFile;
    public final String id;
    public final String inheritsFrom;
    public final String mainClass;
    public final String type;
    public final String jar;
    public final List<Library> libraries;
    public final List<Object> jvmArgs;
    public final List<Object> gameArgs;
    public final Map<String, Object> raw;

    private VersionConfig(Path jsonFile, String id, String inheritsFrom, String mainClass, String type, String jar,
                          List<Library> libraries, List<Object> jvmArgs, List<Object> gameArgs, Map<String, Object> raw) {
        this.jsonFile = jsonFile;
        this.id = id;
        this.inheritsFrom = inheritsFrom;
        this.mainClass = mainClass;
        this.type = type;
        this.jar = jar;
        this.libraries = libraries;
        this.jvmArgs = jvmArgs;
        this.gameArgs = gameArgs;
        this.raw = raw;
    }

    public static VersionConfig load(Path jsonFile) throws IOException {
        String text = Files.readString(jsonFile, StandardCharsets.UTF_8);
        Map<String, Object> root = MiniJson.asMap(MiniJson.parse(text));
        if (root == null) {
            throw new IOException("版本配置不是 JSON 对象: " + jsonFile);
        }
        String fileName = jsonFile.getFileName().toString();
        String id = MiniJson.str(root, "id", fileName.endsWith(".json") ? fileName.substring(0, fileName.length() - 5) : fileName);
        String inheritsFrom = MiniJson.str(root, "inheritsFrom", null);
        String mainClass = MiniJson.str(root, "mainClass", null);
        String type = MiniJson.str(root, "type", null);
        String jar = MiniJson.str(root, "jar", null);

        List<Library> libraries = new ArrayList<>();
        List<Object> libList = MiniJson.asList(root.get("libraries"));
        if (libList != null) {
            for (Object o : libList) {
                Map<String, Object> m = MiniJson.asMap(o);
                if (m == null) {
                    continue;
                }
                String name = MiniJson.str(m, "name", null);
                if (name == null || name.isBlank()) {
                    continue;
                }
                Map<String, Object> downloads = MiniJson.obj(m, "downloads");
                Map<String, Object> artifact = downloads == null ? null : MiniJson.obj(downloads, "artifact");
                String path;
                String sha1;
                String url;
                if (artifact != null) {
                    path = MiniJson.str(artifact, "path", null);
                    sha1 = MiniJson.str(artifact, "sha1", null);
                    url = MiniJson.str(artifact, "url", null);
                } else {
                    path = null;
                    sha1 = null;
                    url = null;
                }
                if (path == null || path.isBlank()) {
                    path = mavenPath(name);
                }
                List<Map<String, Object>> rules = new ArrayList<>();
                List<Object> ruleList = MiniJson.asList(m.get("rules"));
                if (ruleList != null) {
                    for (Object r : ruleList) {
                        Map<String, Object> rm = MiniJson.asMap(r);
                        if (rm != null) {
                            rules.add(rm);
                        }
                    }
                }
                libraries.add(new Library(name, path, sha1, url, rules));
            }
        }

        List<Object> jvmArgs = new ArrayList<>();
        List<Object> gameArgs = new ArrayList<>();
        Map<String, Object> arguments = MiniJson.obj(root, "arguments");
        if (arguments != null) {
            List<Object> jvm = MiniJson.asList(arguments.get("jvm"));
            if (jvm != null) {
                jvmArgs.addAll(jvm);
            }
            List<Object> game = MiniJson.asList(arguments.get("game"));
            if (game != null) {
                gameArgs.addAll(game);
            }
        }
        return new VersionConfig(jsonFile, id, inheritsFrom, mainClass, type, jar, libraries, jvmArgs, gameArgs, root);
    }

    /** Maven 坐标 → libraries 目录下的相对路径。 */
    public static String mavenPath(String name) {
        String n = name;
        String ext = "jar";
        int at = n.indexOf('@');
        if (at >= 0) {
            ext = n.substring(at + 1);
            n = n.substring(0, at);
        }
        String[] parts = n.split(":");
        if (parts.length < 3) {
            return n;
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length >= 4 && !parts[3].isBlank() ? "-" + parts[3] : "";
        return group + "/" + artifact + "/" + version + "/" + artifact + "-" + version + classifier + "." + ext;
    }

    /** 解析 inheritsFrom 继承链，合并库与参数。 */
    public ResolvedVersion resolve(Path versionsDir) {
        List<VersionConfig> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        VersionConfig cur = this;
        while (cur != null) {
            if (!seen.add(cur.id)) {
                throw new IllegalStateException("inheritsFrom 出现循环: " + cur.id);
            }
            chain.add(cur);
            if (chain.size() > 20) {
                throw new IllegalStateException("inheritsFrom 链过长");
            }
            if (cur.inheritsFrom == null || cur.inheritsFrom.isBlank()) {
                break;
            }
            Path parentFile = versionsDir.resolve(cur.inheritsFrom).resolve(cur.inheritsFrom + ".json");
            if (!Files.isRegularFile(parentFile)) {
                throw new IllegalStateException("缺少继承的版本配置 " + cur.inheritsFrom + "（期望路径 " + parentFile + "）");
            }
            try {
                cur = VersionConfig.load(parentFile);
            } catch (IOException e) {
                throw new IllegalStateException("读取版本配置失败 " + parentFile + ": " + e.getMessage(), e);
            }
        }

        Map<String, Library> mergedLibraries = new LinkedHashMap<>();
        List<Object> mergedJvm = new ArrayList<>();
        List<Object> mergedGame = new ArrayList<>();
        String resolvedMainClass = null;
        for (int i = chain.size() - 1; i >= 0; i--) { // 从基础版本到子版本
            VersionConfig c = chain.get(i);
            if (c.mainClass != null && !c.mainClass.isBlank()) {
                resolvedMainClass = c.mainClass;
            }
            for (Library lib : c.libraries) {
                mergedLibraries.put(lib.name, lib);
            }
            mergedJvm.addAll(c.jvmArgs);
            mergedGame.addAll(c.gameArgs);
        }
        VersionConfig base = chain.get(chain.size() - 1);
        // 客户端 jar 的版本 id：与 HMCL/FCL 的 Version.merge 一致，子版本 jar 字段非空时优先，否则继承基础版本
        String jarId = null;
        for (int i = 0; i < chain.size(); i++) {
            String j = chain.get(i).jar;
            if (j != null && !j.isBlank()) {
                jarId = j.trim();
                break;
            }
        }
        if (jarId == null) {
            jarId = base.id;
        }
        return new ResolvedVersion(chain, mergedLibraries, resolvedMainClass, chain.get(0).id, base.id,
                this.type != null ? this.type : base.type, jarId, inferMcVersion(chain, base.id),
                versionsDir, mergedJvm, mergedGame);
    }

    /**
     * 推断版本对应的 Minecraft 版本：
     * 标准继承布局直接用基础版本 id；FCL/PCL 导出的自包含 root 整合包版本（如 "[26.4] Rapid Optimization"）
     * 的 base id 不是原版版本号，需要从 patches 中的 game patch 或 supermc.mcVersion 推断。
     */
    private static String inferMcVersion(List<VersionConfig> chain, String baseId) {
        if (baseId != null && baseId.matches("\\d+(\\.\\d+)+")) {
            return baseId;
        }
        for (VersionConfig c : chain) {
            List<Object> patches = MiniJson.asList(c.raw.get("patches"));
            if (patches != null) {
                for (Object o : patches) {
                    Map<String, Object> patch = MiniJson.asMap(o);
                    if (patch == null) {
                        continue;
                    }
                    String patchId = MiniJson.str(patch, "id", "");
                    String patchVersion = MiniJson.str(patch, "version", "");
                    if ((patchId.equals("game") || patchId.equals("net.minecraft"))
                            && !patchVersion.isBlank()) {
                        return patchVersion;
                    }
                }
            }
            Map<String, Object> supermc = MiniJson.obj(c.raw, "supermc");
            if (supermc != null) {
                String v = MiniJson.str(supermc, "mcVersion", "");
                if (!v.isBlank()) {
                    return v;
                }
            }
        }
        return baseId;
    }

    /** 继承链合并后的版本信息。 */
    public static final class ResolvedVersion {
        public final List<VersionConfig> chain; // 顶层（加载器或 SuperMC）→ 基础原版
        public final Map<String, Library> libraries;
        public final String mainClass;
        public final String topId;
        public final String baseVersion;
        public final String type;
        public final String jarId; // 客户端 jar 对应的版本 id（可能等于基础版本或 root 整合包版本 id）
        public final String mcVersion; // 推断出的 Minecraft 版本（标准布局时等于 baseVersion）
        public final Path versionsDir;
        public final List<Object> jvmArgs;
        public final List<Object> gameArgs;

        ResolvedVersion(List<VersionConfig> chain, Map<String, Library> libraries, String mainClass,
                        String topId, String baseVersion, String type, String jarId, String mcVersion,
                        Path versionsDir, List<Object> jvmArgs, List<Object> gameArgs) {
            this.chain = chain;
            this.libraries = libraries;
            this.mainClass = mainClass;
            this.topId = topId;
            this.baseVersion = baseVersion;
            this.type = type;
            this.jarId = jarId;
            this.mcVersion = mcVersion == null || mcVersion.isBlank() ? baseVersion : mcVersion;
            this.versionsDir = versionsDir;
            this.jvmArgs = jvmArgs;
            this.gameArgs = gameArgs;
        }

        public VersionConfig base() {
            return chain.get(chain.size() - 1);
        }

        public VersionConfig top() {
            return chain.get(0);
        }

        public Path baseClientJar() {
            return versionsDir.resolve(jarId).resolve(jarId + ".jar");
        }

        public Path topJar() {
            return versionsDir.resolve(topId).resolve(topId + ".jar");
        }

        /** 从合并的 mainClass 与库坐标识别加载器；原版返回 null。 */
        public LoaderInfo loaderInfo() {
            String fabric = null;
            String neo = null;
            String forge = null;
            for (VersionConfig c : chain) {
                for (Library lib : c.libraries) {
                    String[] parts = lib.name.split(":");
                    if (parts.length < 3) {
                        continue;
                    }
                    String group = parts[0];
                    String artifact = parts[1];
                    String version = parts[2];
                    if (group.equals("net.fabricmc") && artifact.equals("fabric-loader") && fabric == null) {
                        fabric = version;
                    }
                    if (group.equals("net.neoforged") && artifact.equals("neoforge") && neo == null) {
                        neo = version;
                    }
                    if (group.equals("net.minecraftforge") && artifact.equals("forge") && forge == null) {
                        forge = version;
                    }
                }
            }
            String mc = mainClass == null ? "" : mainClass;
            if (fabric == null && mc.contains("fabricmc")) {
                fabric = "unknown";
            }
            if (neo == null && mc.contains("neoforged")) {
                neo = "unknown";
            }
            if (forge == null && mc.contains("minecraftforge")) {
                forge = "unknown";
            }
            if (fabric != null) {
                return new LoaderInfo(LoaderType.FABRIC, fabric);
            }
            if (neo != null) {
                return new LoaderInfo(LoaderType.NEOFORGE, neo);
            }
            if (forge != null) {
                return new LoaderInfo(LoaderType.FORGE, forge);
            }
            return null;
        }
    }
}
