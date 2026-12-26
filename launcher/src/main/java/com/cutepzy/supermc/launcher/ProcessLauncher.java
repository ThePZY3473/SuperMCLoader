package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.json.MiniJson;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 子进程委托启动：用目标版本（加载器版本或原版）的版本配置构建独立 JVM 命令行，
 * 复用 --gameDir/账号等原始参数，附加 -javaagent 以及 SuperMCLoader 系统属性，
 * 然后 inheritIO 启动并等待子进程退出。
 */
public final class ProcessLauncher {
    private ProcessLauncher() {
    }

    public static List<String> buildCommand(VersionConfig.ResolvedVersion target,
                                            List<Path> librariesDirs,
                                            Path gameDir,
                                            List<String> originalArgs,
                                            Path agentJar,
                                            String loaderLabel,
                                            Consumer<String> log) {
        return buildCommand(target, librariesDirs, gameDir, originalArgs, agentJar, loaderLabel, log,
                isMioWrappedParent());
    }

    /**
     * 包级重载：fclCompat=true 时启用 FCL(MioLaunchWrapper) 兼容模式——
     * 继承父 JVM 的平台属性/代理参数与父 classpath 中 FCL 注入的运行时（自带 LWJGL、MioLaunchWrapper 等），
     * 并以 mio.Wrapper 作为包装主类启动目标加载器。
     */
    static List<String> buildCommand(VersionConfig.ResolvedVersion target,
                                     List<Path> librariesDirs,
                                     Path gameDir,
                                     List<String> originalArgs,
                                     Path agentJar,
                                     String loaderLabel,
                                     Consumer<String> log,
                                     boolean fclCompat) {
        // ---------- classpath ----------
        LinkedHashSet<Path> cp = new LinkedHashSet<>();
        List<String> parentLwjgl = new ArrayList<>();
        List<String> parentOtherCp = new ArrayList<>();
        if (fclCompat) {
            for (String entry : parentClasspathEntries()) {
                Path p = Path.of(entry);
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String norm = entry.replace('\\', '/');
                String fileName = p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (fileName.startsWith("lwjgl") || norm.contains("/lwjgl/")) {
                    parentLwjgl.add(entry);
                } else {
                    parentOtherCp.add(entry);
                }
            }
            // FCL 将自带的 LWJGL 放在 classpath 最前，并过滤掉版本 json 中的 org.lwjgl 库
            for (String entry : parentLwjgl) {
                cp.add(Path.of(entry));
            }
        }
        List<String> missingLibs = new ArrayList<>();
        for (VersionConfig.Library lib : target.libraries.values()) {
            if (!Rules.allows(lib.rules())) {
                continue;
            }
            if (isNativeClassifier(lib.name())) {
                continue;
            }
            if (fclCompat && lib.name().contains("org.lwjgl")) {
                continue; // 由 FCL 自带 LWJGL 提供
            }
            Path file = findLibrary(lib.path(), librariesDirs);
            if (file == null) {
                if (fclCompat) {
                    missingLibs.add(lib.name());
                } else {
                    log.accept("警告: 找不到库 " + lib.name() + "（" + lib.path() + "），已跳过");
                }
                continue;
            }
            cp.add(file);
        }
        Path baseJar = target.baseClientJar();
        if (Files.isRegularFile(baseJar)) {
            cp.add(baseJar);
        } else {
            log.accept("警告: 缺少基础客户端 jar " + baseJar);
        }
        Path topJar = target.topJar();
        if (!topJar.equals(baseJar) && Files.isRegularFile(topJar)) {
            cp.add(topJar);
        }
        if (fclCompat) {
            // 追加父 classpath 的其余条目（FCL 替换的 JNA/OSHI/ASM、MioLaunchWrapper、FCL 自己的 LWJGL 依赖等）
            for (String entry : parentOtherCp) {
                cp.add(Path.of(entry));
            }
            for (String name : missingLibs) {
                String artifact = libraryArtifact(name);
                if (!parentClasspathProvides(artifact)) {
                    log.accept("警告: 找不到库 " + name + "，且父进程 classpath 中未找到替代，已跳过");
                }
            }
        }
        String classpath = cp.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));

        // ---------- 占位符 ----------
        String parentLibPath = System.getProperty("java.library.path", "");
        String nativesDir = firstPath(parentLibPath);
        if (nativesDir.isBlank()) {
            nativesDir = gameDir.resolve(".superloader").resolve("natives").toString();
        }
        Map<String, String> ph = new HashMap<>();
        ph.put("natives_directory", nativesDir);
        ph.put("launcher_name", "supermc");
        ph.put("launcher_version", "1.0.0");
        ph.put("classpath", classpath);
        ph.put("classpath_separator", File.pathSeparator);
        ph.put("library_directory", librariesDirs.isEmpty() ? "" : librariesDirs.get(0).toString());
        ph.put("primary_jar", (Files.isRegularFile(topJar) ? topJar : baseJar).toString());
        ph.put("version_name", target.topId);
        ph.put("game_directory", gameDir.toString());
        ph.put("assets_root", argValue(originalArgs, "--assetsDir", gameDir.resolve("assets").toString()));
        String assetIndexName = null;
        Object assetIndexObj = target.base().raw.get("assetIndex");
        if (assetIndexObj instanceof Map<?, ?>) {
            assetIndexName = MiniJson.str(MiniJson.asMap(assetIndexObj), "id", null);
        } else if (assetIndexObj != null) {
            assetIndexName = String.valueOf(assetIndexObj);
        }
        if (assetIndexName == null || assetIndexName.isBlank()) {
            assetIndexName = argValue(originalArgs, "--assetIndex", "");
        }
        ph.put("assets_index_name", assetIndexName);

        // ---------- JVM 参数 ----------
        List<String> cmd = new ArrayList<>();
        cmd.add(javaBinary());
        long maxMem = Runtime.getRuntime().maxMemory();
        if (maxMem > 0 && maxMem < Long.MAX_VALUE) {
            cmd.add("-Xmx" + Math.max(256L, maxMem / (1024L * 1024L)) + "m");
        }
        if (!parentLibPath.isBlank()) {
            cmd.add("-Djava.library.path=" + parentLibPath);
        }
        if (agentJar != null) {
            cmd.add("-javaagent:" + agentJar.toAbsolutePath());
        }
        cmd.add("-Dsupermc.gameDir=" + gameDir.toAbsolutePath());
        cmd.add("-Dsupermc.mcVersion=" + target.mcVersion);
        cmd.add("-Dsupermc.loader=" + loaderLabel);
        cmd.add("-Dsupermc.launcherVersion=1.0.0");

        if (fclCompat) {
            appendParentJvmArgs(cmd, parentJvmArgs(), baseJar);
        }

        for (Object entry : target.jvmArgs) {
            for (String raw : expandArgEntry(entry)) {
                if (raw.equals("-cp") || raw.equals("-classpath") || raw.equals("${classpath}")) {
                    continue; // 由我们自己追加 -cp
                }
                if (raw.equals(target.mainClass) || raw.equals(target.base().mainClass)) {
                    continue;
                }
                String s = substitute(raw, ph);
                if (s.startsWith("-Djava.library.path=")) {
                    continue; // 已使用父进程 natives 路径
                }
                cmd.add(s);
            }
        }
        cmd.add("-cp");
        cmd.add(classpath);
        if (fclCompat) {
            cmd.add("mio.Wrapper");
        }
        cmd.add(target.mainClass);

        // ---------- 游戏参数 ----------
        List<String> gameArgs = new ArrayList<>(originalArgs);
        int versionIndex = gameArgs.indexOf("--version");
        if (versionIndex >= 0 && versionIndex + 1 < gameArgs.size()) {
            gameArgs.set(versionIndex + 1, target.topId);
        } else {
            gameArgs.add("--version");
            gameArgs.add(target.topId);
        }
        Set<String> present = new HashSet<>(gameArgs);
        for (VersionConfig c : target.chain) {
            if (c == target.base()) {
                continue; // 原版游戏参数已在原始参数中
            }
            for (Object entry : c.gameArgs) {
                for (String raw : expandArgEntry(entry)) {
                    String s = substitute(raw, ph);
                    if (s.startsWith("--") && present.contains(s)) {
                        continue;
                    }
                    gameArgs.add(s);
                    present.add(s);
                }
            }
        }
        cmd.addAll(gameArgs);
        return cmd;
    }

    public static int launch(List<String> command, Path gameDir, Consumer<String> log)
            throws IOException, InterruptedException {
        log.accept("启动命令: " + String.join(" ", command));
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(gameDir.toFile());
        pb.inheritIO();
        Process process = pb.start();
        return process.waitFor();
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private static boolean isNativeClassifier(String name) {
        String n = name;
        int at = n.indexOf('@');
        if (at >= 0) {
            n = n.substring(0, at);
        }
        String[] parts = n.split(":");
        return parts.length >= 4 && parts[3].startsWith("natives-");
    }

    /** 当前进程是否由 FCL 的 MioLaunchWrapper（主类 mio.Wrapper）启动。 */
    static boolean isMioWrappedParent() {
        String cmd = System.getProperty("sun.java.command", "");
        return cmd.contains("mio.Wrapper");
    }

    private static List<String> parentClasspathEntries() {
        String cp = System.getProperty("java.class.path", "");
        if (cp.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String entry : cp.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (!entry.isBlank()) {
                out.add(entry);
            }
        }
        return out;
    }

    private static List<String> parentJvmArgs() {
        try {
            return new ArrayList<>(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
        } catch (Throwable t) {
            return List.of();
        }
    }

    /**
     * 继承父 JVM 参数，使 FCL 等启动器注入的 Android 平台属性、LWJGL 本地库路径、Cacio/Mio 代理等继续生效；
     * 过滤掉由本启动器重新生成的参数（堆大小、classpath、supermc 属性、minecraft.client.jar 等）。
     */
    static void appendParentJvmArgs(List<String> out, List<String> parentArgs, Path targetClientJar) {
        for (int i = 0; i < parentArgs.size(); i++) {
            String a = parentArgs.get(i);
            if (a.equals("--add-exports") || a.equals("--add-opens") || a.equals("--add-reads")
                    || a.equals("--add-modules") || a.equals("--patch-module")) {
                if (i + 1 < parentArgs.size()) {
                    String v = parentArgs.get(++i);
                    if (v.startsWith("com.cutepzy.supermc")) {
                        continue; // 入口自身的 --add-exports，不适用于目标加载器
                    }
                    out.add(a);
                    out.add(v);
                }
                continue;
            }
            if ((a.startsWith("--add-exports=") || a.startsWith("--add-opens=")) && a.contains("com.cutepzy.supermc")) {
                continue;
            }
            if (a.equals("-cp") || a.equals("-classpath") || a.equals("--class-path")) {
                i++;
                continue;
            }
            if (a.startsWith("-Xmx") || a.startsWith("-Xms")
                    || a.startsWith("-Dsupermc.")
                    || a.startsWith("-Djava.library.path=")
                    || a.startsWith("-Dminecraft.client.jar=")
                    || a.startsWith("-Djava.class.path=")) {
                continue;
            }
            if (a.startsWith("-javaagent:") && a.contains("supermc-agent")) {
                continue; // 由本次启动统一附加
            }
            out.add(a);
        }
        if (targetClientJar != null) {
            out.add("-Dminecraft.client.jar=" + targetClientJar.toAbsolutePath());
        }
    }

    static String libraryArtifact(String name) {
        String n = name;
        int at = n.indexOf('@');
        if (at >= 0) {
            n = n.substring(0, at);
        }
        String[] parts = n.split(":");
        return parts.length >= 2 ? parts[1] : n;
    }

    static boolean parentClasspathProvides(String artifact) {
        if (artifact == null || artifact.isBlank()) {
            return false;
        }
        String prefix = artifact + "-";
        for (String entry : parentClasspathEntries()) {
            Path p = Path.of(entry);
            String fileName = p.getFileName() == null ? "" : p.getFileName().toString();
            if (fileName.startsWith(prefix) || fileName.equals(artifact + ".jar")) {
                return true;
            }
        }
        return false;
    }

    private static Path findLibrary(String relativePath, List<Path> librariesDirs) {
        if (relativePath == null) {
            return null;
        }
        for (Path dir : librariesDirs) {
            Path p = dir.resolve(relativePath);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static List<String> expandArgEntry(Object entry) {
        List<String> out = new ArrayList<>();
        if (entry instanceof String s) {
            out.add(s);
            return out;
        }
        Map<String, Object> m = MiniJson.asMap(entry);
        if (m == null) {
            return out;
        }
        Object rulesObj = m.get("rules");
        if (rulesObj instanceof List<?> rules && !Rules.allows(rules)) {
            return out;
        }
        Object value = m.get("value");
        if (value instanceof String s) {
            out.add(s);
        } else if (value instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof String s) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private static String substitute(String s, Map<String, String> ph) {
        String out = s;
        for (Map.Entry<String, String> e : ph.entrySet()) {
            if (out.contains("${")) {
                out = out.replace("${" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue());
            }
        }
        return out;
    }

    private static String firstPath(String pathList) {
        if (pathList == null || pathList.isBlank()) {
            return "";
        }
        for (String p : pathList.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (!p.isBlank()) {
                return p;
            }
        }
        return "";
    }

    private static String argValue(List<String> args, String key, String def) {
        int i = args.indexOf(key);
        if (i >= 0 && i + 1 < args.size()) {
            return args.get(i + 1);
        }
        return def;
    }

    private static String javaBinary() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }

    /** 供测试/诊断使用：返回一个不会被使用的占位 map 结构，便于检查。 */
    static Map<String, String> emptyPlaceholders() {
        return new LinkedHashMap<>();
    }
}
