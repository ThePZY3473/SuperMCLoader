package com.cutepzy.supermc.setup;

import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SuperMC 启动入口生成工具：
 * 把 supermc-launcher 与 supermc-agent 复制到 &lt;libraries&gt;/com/cutepzy/supermc/，
 * 并在 &lt;versions&gt;/SuperMCLoader-&lt;mcVersion&gt;/ 下写入版本配置，
 * 使官方启动器、HMCL、PCL2 等可以在版本列表中直接选择 "SuperMCLoader-&lt;mcVersion&gt;" 启动。
 *
 * 用法：
 *   java -jar supermc-setup.jar --game-dir &lt;实例目录&gt; --mc-version &lt;26.4|26.4.1&gt;
 *        [--launcher-root &lt;启动器根目录&gt;] [--versions-dir &lt;versions 目录&gt;] [--libraries-dir &lt;libraries 目录&gt;]
 *        [--launcher-jar &lt;supermc-launcher jar&gt;] [--agent-jar &lt;supermc-agent jar&gt;]
 */
public final class SetupMain {
    private SetupMain() {
    }

    public static final String VERSION = "1.0.0";
    public static final Set<String> SUPPORTED_MC = Set.of("26.4", "26.4.1");
    public static final String LAUNCHER_GROUP_PATH = "com/cutepzy/supermc";

    public static void main(String[] args) {
        try {
            int code = run(args);
            System.exit(code);
        } catch (Exception e) {
            System.err.println("错误: " + e.getMessage());
            System.exit(1);
        }
    }

    public static int run(String[] args) throws IOException {
        Map<String, String> opts = parseArgs(args);
        if (opts.containsKey("help") || opts.containsKey("h")) {
            printUsage();
            return 0;
        }
        Path gameDir = Path.of(opts.getOrDefault("game-dir", ".")).toAbsolutePath().normalize();
        String mcVersion = opts.getOrDefault("mc-version", "26.4.1").trim();
        if (!SUPPORTED_MC.contains(mcVersion)) {
            throw new IllegalArgumentException("不支持的 Minecraft 版本 " + mcVersion + "，仅支持 " + SUPPORTED_MC);
        }
        if (!opts.containsKey("mc-version") && opts.containsKey("game-dir")) {
            // 未显式给版本时使用默认 26.4.1 并提示
            System.out.println("提示: 未指定 --mc-version，使用默认 26.4.1");
        }

        Path versionsDir = resolveVersionsDir(gameDir, opts);
        Path librariesDir = resolveLibrariesDir(gameDir, versionsDir, opts);

        Path launcherJar = opts.containsKey("launcher-jar")
                ? Path.of(opts.get("launcher-jar")).toAbsolutePath().normalize()
                : findJar("supermc-launcher", "supermc-launcher");
        Path agentJar = opts.containsKey("agent-jar")
                ? Path.of(opts.get("agent-jar")).toAbsolutePath().normalize()
                : findJar("supermc-agent", "supermc-agent");
        if (launcherJar == null || !Files.isRegularFile(launcherJar)) {
            throw new IOException("找不到 supermc-launcher jar，请用 --launcher-jar 指定（先在 CI/构建目录找到 supermc-launcher-1.0.0.jar）");
        }
        if (agentJar == null || !Files.isRegularFile(agentJar)) {
            throw new IOException("找不到 supermc-agent jar，请用 --agent-jar 指定（先在 CI/构建目录找到 supermc-agent-1.0.0.jar）");
        }

        Path libTargetDir = librariesDir.resolve(LAUNCHER_GROUP_PATH);
        Files.createDirectories(libTargetDir);
        Path launcherTarget = libTargetDir.resolve("supermc-launcher-" + VERSION + ".jar");
        Path agentTarget = libTargetDir.resolve("supermc-agent-" + VERSION + ".jar");
        copy(launcherJar, launcherTarget);
        copy(agentJar, agentTarget);

        String versionId = "SuperMCLoader-" + mcVersion;
        Path versionDir = versionsDir.resolve(versionId);
        Files.createDirectories(versionDir);

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("path", LAUNCHER_GROUP_PATH + "/supermc-launcher-" + VERSION + ".jar");
        artifact.put("sha1", HashUtil.sha1(launcherTarget));
        artifact.put("size", Files.size(launcherTarget));
        artifact.put("url", "");
        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("artifact", artifact);
        Map<String, Object> library = new LinkedHashMap<>();
        library.put("name", "com.cutepzy.supermc:supermc-launcher:" + VERSION);
        library.put("downloads", downloads);

        Map<String, Object> supermc = new LinkedHashMap<>();
        supermc.put("mcVersion", mcVersion);
        supermc.put("agentJar", LAUNCHER_GROUP_PATH + "/supermc-agent-" + VERSION + ".jar");

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("id", versionId);
        root.put("inheritsFrom", mcVersion);
        root.put("jar", mcVersion);
        root.put("type", "release");
        root.put("mainClass", "com.cutepzy.supermc.launcher.SuperMcMain");
        root.put("libraries", List.of(library));
        root.put("supermc", supermc);

        Path versionJson = versionDir.resolve(versionId + ".json");
        Files.writeString(versionJson, MiniJson.stringify(root, true) + "\n", StandardCharsets.UTF_8);

        System.out.println("SuperMCLoader 启动入口已生成：");
        System.out.println("  版本 ID : " + versionId);
        System.out.println("  版本配置: " + versionJson);
        System.out.println("  启动器库: " + launcherTarget);
        System.out.println("  Agent  : " + agentTarget);
        System.out.println("  基础版本: " + mcVersion);
        System.out.println();
        System.out.println("下一步：在启动器中选择 \"" + versionId + "\" 启动。");
        System.out.println("安装 Forge / NeoForge / Fabric 后，再次选择该入口启动即可自动检测并委托给对应加载器；");
        System.out.println("只启动原版或其他版本时，SuperMCLoader 不参与。");
        return 0;
    }

    // ------------------------------------------------------------------
    // 目录解析
    // ------------------------------------------------------------------

    private static Path resolveVersionsDir(Path gameDir, Map<String, String> opts) {
        if (opts.containsKey("versions-dir")) {
            return Path.of(opts.get("versions-dir")).toAbsolutePath().normalize();
        }
        if (opts.containsKey("launcher-root")) {
            return Path.of(opts.get("launcher-root")).toAbsolutePath().normalize().resolve("versions");
        }
        // 与 LauncherLocator 类似的推导：向上查找 versions
        Path cur = gameDir;
        for (int i = 0; i <= 4 && cur != null; i++) {
            if (cur.getFileName() != null && cur.getFileName().toString().equals("versions")) {
                return cur;
            }
            if (Files.isDirectory(cur.resolve("versions"))) {
                return cur.resolve("versions");
            }
            cur = cur.getParent();
        }
        return gameDir.resolve("versions");
    }

    private static Path resolveLibrariesDir(Path gameDir, Path versionsDir, Map<String, String> opts) {
        if (opts.containsKey("libraries-dir")) {
            return Path.of(opts.get("libraries-dir")).toAbsolutePath().normalize();
        }
        if (opts.containsKey("launcher-root")) {
            return Path.of(opts.get("launcher-root")).toAbsolutePath().normalize().resolve("libraries");
        }
        if (versionsDir.getFileName() != null && versionsDir.getFileName().toString().equals("versions")
                && versionsDir.getParent() != null) {
            return versionsDir.getParent().resolve("libraries");
        }
        return gameDir.resolve("libraries");
    }

    // ------------------------------------------------------------------
    // jar 查找
    // ------------------------------------------------------------------

    private static Path findJar(String propPrefix, String filePrefix) {
        List<Path> searchDirs = new ArrayList<>();
        try {
            var source = SetupMain.class.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                Path self = Path.of(source.getLocation().toURI()).toAbsolutePath().normalize();
                Path dir = Files.isDirectory(self) ? self : self.getParent();
                if (dir != null) {
                    searchDirs.add(dir);
                    // 开发布局：setup/build/libs → 项目根
                    Path p = dir;
                    for (int i = 0; i < 3 && p != null; i++) {
                        p = p.getParent();
                        if (p != null) {
                            searchDirs.add(p.resolve("launcher").resolve("build").resolve("libs"));
                            searchDirs.add(p.resolve("agent").resolve("build").resolve("libs"));
                            searchDirs.add(p.resolve("setup").resolve("build").resolve("libs"));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        searchDirs.add(Path.of("").toAbsolutePath().resolve("launcher").resolve("build").resolve("libs"));
        searchDirs.add(Path.of("").toAbsolutePath().resolve("agent").resolve("build").resolve("libs"));
        searchDirs.add(Path.of("").toAbsolutePath());

        for (Path dir : searchDirs) {
            if (dir == null || !Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, filePrefix + "*.jar")) {
                for (Path p : ds) {
                    String name = p.getFileName().toString();
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    if (name.endsWith("-sources.jar") || name.endsWith("-javadoc.jar") || name.endsWith("-plain.jar")) {
                        continue;
                    }
                    if (name.equals("supermc-setup.jar")) {
                        continue;
                    }
                    return p;
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static void copy(Path source, Path target) throws IOException {
        if (Files.exists(target) && Files.isSameFile(source, target)) {
            return;
        }
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                continue;
            }
            String key = a.substring(2);
            if (key.equals("help") || key.equals("h")) {
                map.put("help", "true");
                continue;
            }
            int eq = key.indexOf('=');
            if (eq > 0) {
                map.put(key.substring(0, eq), key.substring(eq + 1));
            } else if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                map.put(key, args[++i]);
            } else {
                map.put(key, "true");
            }
        }
        return map;
    }

    private static void printUsage() {
        System.out.println("SuperMCLoader 启动入口生成工具 " + VERSION);
        System.out.println("用法: java -jar supermc-setup.jar --game-dir <实例目录> --mc-version <26.4|26.4.1>");
        System.out.println("      [--launcher-root <启动器根目录>] [--versions-dir <versions 目录>] [--libraries-dir <libraries 目录>]");
        System.out.println("      [--launcher-jar <supermc-launcher jar>] [--agent-jar <supermc-agent jar>]");
    }
}
