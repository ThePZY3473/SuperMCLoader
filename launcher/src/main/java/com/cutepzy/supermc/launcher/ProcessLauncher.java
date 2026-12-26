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
        // ---------- classpath ----------
        LinkedHashSet<Path> cp = new LinkedHashSet<>();
        for (VersionConfig.Library lib : target.libraries.values()) {
            if (!Rules.allows(lib.rules())) {
                continue;
            }
            if (isNativeClassifier(lib.name())) {
                continue;
            }
            Path file = findLibrary(lib.path(), librariesDirs);
            if (file == null) {
                log.accept("警告: 找不到库 " + lib.name() + "（" + lib.path() + "），已跳过");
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
        cmd.add("-Dsupermc.mcVersion=" + target.baseVersion);
        cmd.add("-Dsupermc.loader=" + loaderLabel);
        cmd.add("-Dsupermc.launcherVersion=1.0.0");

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
