package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 严格加载器检测（不询问用户）：
 *  1. 扫描 versions/* 的版本配置，解析 inheritsFrom 链，按库坐标/mainClass 识别 Forge/NeoForge/Fabric；
 *  2. 校验基础版本与当前实例的 Minecraft 版本一致（26.4 / 26.4.1）；
 *  3. 校验加载器引入的库 jar 存在且 SHA-1 与版本 json 一致，原版库 jar 存在；
 *  4. 参考 launcher_profiles.json 的 lastVersionId，多候选取最新匹配；
 *  5. 全部失败则返回空（调用方按原版启动）。
 * 另支持从 Prism/MultiMC 的 mmc-pack.json 识别加载器（此类结果无法直接委托启动，versionJson 为 null）。
 */
public final class LoaderDetector {
    private LoaderDetector() {
    }

    public static final Set<String> SUPPORTED_MC = Set.of("26.4", "26.4.1");

    public record DetectedLoader(
            LoaderType loader,
            String versionId,
            Path versionJson,
            String mcVersion,
            String loaderVersion
    ) {
        public boolean launchable() {
            return versionJson != null;
        }
    }

    private record Candidate(DetectedLoader loader, boolean preferred) {
    }

    public static Optional<DetectedLoader> detect(LauncherLocator.Context ctx, String expectedMcVersion,
                                                  Consumer<String> log) {
        return detect(ctx, expectedMcVersion, log, ProcessLauncher.isMioWrappedParent());
    }

    /**
     * 包级重载：fclCompat=true 时按 FCL 的 LibFilter 行为放宽运行时由 FCL 提供的库
     * （自带 LWJGL、jinput/twitch 平台库、父 classpath 中的替换版本），其余仍严格校验。
     */
    static Optional<DetectedLoader> detect(LauncherLocator.Context ctx, String expectedMcVersion,
                                           Consumer<String> log, boolean fclCompat) {
        String expected = expectedMcVersion == null || expectedMcVersion.isBlank() ? null : expectedMcVersion.trim();
        if (expected != null && !SUPPORTED_MC.contains(expected)) {
            log.accept("当前实例 Minecraft 版本 " + expected + " 不在支持范围 " + SUPPORTED_MC + " 内，仍按该版本严格匹配");
        }

        LinkedHashSet<String> profileVersionIds = readProfileVersionIds(ctx, log);
        List<Candidate> candidates = new ArrayList<>();

        for (Path versionsDir : ctx.versionsDirs) {
            if (!Files.isDirectory(versionsDir)) {
                continue;
            }
            List<Path> subDirs = new ArrayList<>();
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(versionsDir)) {
                for (Path p : ds) {
                    if (Files.isDirectory(p)) {
                        subDirs.add(p);
                    }
                }
            } catch (IOException e) {
                log.accept("无法读取 versions 目录 " + versionsDir + ": " + e.getMessage());
                continue;
            }
            subDirs.sort(Comparator.comparing(p -> p.getFileName().toString()));

            for (Path sub : subDirs) {
                String id = sub.getFileName().toString();
                if (id.startsWith("SuperMCLoader")) {
                    continue; // 跳过自己的入口
                }
                if (SUPPORTED_MC.contains(id)) {
                    continue; // 纯原版基础版本，不含加载器
                }
                Path json = sub.resolve(id + ".json");
                if (!Files.isRegularFile(json)) {
                    continue;
                }
                try {
                    VersionConfig config = VersionConfig.load(json);
                    VersionConfig.ResolvedVersion resolved = config.resolve(versionsDir);
                    // mcVersion：标准继承版本为基础版本 id；FCL/PCL 导出的 root 整合包版本从 patches 推断
                    String mc = resolved.mcVersion;
                    if (expected != null) {
                        if (!expected.equals(mc)) {
                            continue;
                        }
                    } else if (!SUPPORTED_MC.contains(mc)) {
                        continue;
                    }
                    VersionConfig.LoaderInfo info = resolved.loaderInfo();
                    if (info == null) {
                        continue;
                    }
                    String invalid = validate(resolved, ctx.librariesDirs, fclCompat);
                    if (invalid != null) {
                        log.accept("候选 " + id + "（" + info.loader().displayName() + "）未通过严格校验: " + invalid);
                        continue;
                    }
                    DetectedLoader dl = new DetectedLoader(info.loader(), id, json, mc, info.version());
                    boolean preferred = profileVersionIds.contains(id);
                    candidates.add(new Candidate(dl, preferred));
                    log.accept("候选 " + id + "：加载器=" + info.loader().displayName()
                            + "，MC=" + mc + "，版本=" + info.version()
                            + "，校验通过" + (preferred ? "，且在 lastVersionId 中" : ""));
                } catch (IOException | RuntimeException e) {
                    log.accept("解析候选 " + id + " 失败: " + e.getMessage());
                }
            }
        }

        if (!candidates.isEmpty()) {
            candidates.sort((a, b) -> {
                if (a.preferred != b.preferred) {
                    return a.preferred ? -1 : 1;
                }
                return -compareVersionIds(a.loader.versionId(), b.loader.versionId());
            });
            return Optional.of(candidates.get(0).loader);
        }

        // 没有可委托的标准版本配置时，尝试 Prism/MultiMC mmc-pack.json 识别（仅用于识别/收纳）
        Optional<DetectedLoader> prism = detectPrism(ctx, expected, log);
        if (prism.isPresent()) {
            return prism;
        }
        log.accept("未检测到通过严格校验的加载器，将按原版启动");
        return Optional.empty();
    }

    // ------------------------------------------------------------------
    // 严格校验
    // ------------------------------------------------------------------

    /** 返回 null 表示通过，否则返回失败原因。 */
    private static String validate(VersionConfig.ResolvedVersion resolved, List<Path> librariesDirs,
                                   boolean fclCompat) {
        Path baseJar = resolved.baseClientJar();
        if (!Files.isRegularFile(baseJar)) {
            return "缺少基础客户端 jar " + baseJar;
        }
        List<VersionConfig> chain = resolved.chain;
        VersionConfig baseConfig = resolved.base();
        // 继承链链内非基础配置（加载器本身）的库：存在 + SHA-1 一致
        for (VersionConfig c : chain) {
            if (c == baseConfig) {
                continue;
            }
            for (VersionConfig.Library lib : c.libraries) {
                if (!Rules.allows(lib.rules())) {
                    continue;
                }
                Path file = findLibrary(lib.path(), librariesDirs);
                if (file == null) {
                    if (fclCompat && runtimeProvidesLibrary(lib.name())) {
                        continue; // 例如 FCL 过滤掉版本 json 中的 org.lwjgl，改用自带 LWJGL
                    }
                    return "缺少加载器库 " + lib.name() + "（" + lib.path() + "）";
                }
                if (lib.sha1() != null && !lib.sha1().isBlank()) {
                    try {
                        String actual = HashUtil.sha1(file);
                        if (!actual.equalsIgnoreCase(lib.sha1().trim())) {
                            return "库 SHA-1 不一致 " + lib.name() + "：期望 " + lib.sha1() + "，实际 " + actual;
                        }
                    } catch (IOException e) {
                        return "无法校验库 " + lib.name() + ": " + e.getMessage();
                    }
                }
            }
        }
        // 基础原版库：只检查文件存在
        for (VersionConfig.Library lib : baseConfig.libraries) {
            if (!Rules.allows(lib.rules())) {
                continue;
            }
            if (findLibrary(lib.path(), librariesDirs) != null) {
                continue;
            }
            if (fclCompat && runtimeProvidesLibrary(lib.name())) {
                continue;
            }
            return "缺少原版库 " + lib.name();
        }
        return null;
    }

    /** FCL 启动前会过滤/替换部分库并由运行时提供；仅在 FCL 兼容模式下调用。 */
    private static boolean runtimeProvidesLibrary(String name) {
        if (name == null) {
            return false;
        }
        if (name.contains("org.lwjgl") || name.contains("jinput-platform") || name.contains("twitch-platform")) {
            return true;
        }
        // FCL 不会下载/提供平台原生分类器库（如 netty epoll 的 linux-aarch_64、jtracy 的 natives-linux），
        // 其 getClasspath 也会跳过缺失文件；Netty 等在 Android 上会回退到 NIO。
        if (isPlatformNativeClassifier(name)) {
            return true;
        }
        String artifact = ProcessLauncher.libraryArtifact(name);
        return ProcessLauncher.parentClasspathProvides(artifact);
    }

    /** 是否为带平台原生分类器的库坐标，例如 io.netty:netty-transport-native-epoll:4.2.19.Final:linux-aarch_64。 */
    private static boolean isPlatformNativeClassifier(String name) {
        String n = name;
        int at = n.indexOf('@');
        if (at >= 0) {
            n = n.substring(0, at);
        }
        String[] parts = n.split(":");
        if (parts.length < 4) {
            return false;
        }
        String classifier = parts[3].toLowerCase(java.util.Locale.ROOT);
        return classifier.startsWith("natives-") || classifier.startsWith("linux-")
                || classifier.startsWith("windows-") || classifier.startsWith("osx-")
                || classifier.startsWith("macos-");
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

    // ------------------------------------------------------------------
    // launcher_profiles.json
    // ------------------------------------------------------------------

    private static LinkedHashSet<String> readProfileVersionIds(LauncherLocator.Context ctx, Consumer<String> log) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (Path file : ctx.profilesFiles) {
            try {
                Map<String, Object> root = MiniJson.asMap(MiniJson.parse(Files.readString(file, StandardCharsets.UTF_8)));
                Map<String, Object> profiles = root == null ? null : MiniJson.obj(root, "profiles");
                if (profiles == null) {
                    continue;
                }
                for (Object value : profiles.values()) {
                    Map<String, Object> profile = MiniJson.asMap(value);
                    if (profile == null) {
                        continue;
                    }
                    String last = MiniJson.str(profile, "lastVersionId", null);
                    if (last != null && !last.isBlank()) {
                        ids.add(last);
                    }
                }
            } catch (IOException | RuntimeException e) {
                log.accept("读取 " + file + " 失败: " + e.getMessage());
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------
    // Prism / MultiMC
    // ------------------------------------------------------------------

    private static Optional<DetectedLoader> detectPrism(LauncherLocator.Context ctx, String expected, Consumer<String> log) {
        if (ctx.prismInstanceDir == null) {
            return Optional.empty();
        }
        Path mmcPack = ctx.prismInstanceDir.resolve("mmc-pack.json");
        if (!Files.isRegularFile(mmcPack)) {
            return Optional.empty();
        }
        try {
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(Files.readString(mmcPack, StandardCharsets.UTF_8)));
            List<Object> components = root == null ? null : MiniJson.asList(root.get("components"));
            if (components == null) {
                return Optional.empty();
            }
            String mcVersion = null;
            String loaderUid = null;
            String loaderVersion = null;
            for (Object o : components) {
                Map<String, Object> comp = MiniJson.asMap(o);
                if (comp == null) {
                    continue;
                }
                String uid = MiniJson.str(comp, "uid", "");
                String version = MiniJson.str(comp, "version", "");
                if (uid.equals("net.minecraft")) {
                    mcVersion = version;
                } else if (uid.equals("net.fabricmc.fabric-loader")
                        || uid.equals("net.neoforged") || uid.equals("net.neoforged.neoforge")
                        || uid.equals("net.minecraftforge")) {
                    loaderUid = uid;
                    loaderVersion = version;
                }
            }
            if (mcVersion == null || loaderUid == null) {
                return Optional.empty();
            }
            if (expected != null ? !mcVersion.equals(expected) : !SUPPORTED_MC.contains(mcVersion)) {
                log.accept("Prism 实例组件版本 " + mcVersion + " 与当前实例不匹配");
                return Optional.empty();
            }
            LoaderType type = switch (loaderUid) {
                case "net.fabricmc.fabric-loader" -> LoaderType.FABRIC;
                case "net.minecraftforge" -> LoaderType.FORGE;
                default -> LoaderType.NEOFORGE;
            };
            if (!prismLibrariesExist(ctx, type, loaderVersion)) {
                log.accept("Prism 实例加载器库不完整，忽略 " + loaderUid + " " + loaderVersion);
                return Optional.empty();
            }
            DetectedLoader dl = new DetectedLoader(type, "prism-" + loaderUid + "-" + loaderVersion,
                    null, mcVersion, loaderVersion);
            log.accept("从 Prism/MultiMC mmc-pack.json 识别到 " + type.displayName() + " " + loaderVersion
                    + "（MC " + mcVersion + "），但该布局无法委托启动，仅用于识别/收纳");
            return Optional.of(dl);
        } catch (IOException | RuntimeException e) {
            log.accept("读取 mmc-pack.json 失败: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean prismLibrariesExist(LauncherLocator.Context ctx, LoaderType type, String version) {
        String rel;
        if (type == LoaderType.FABRIC) {
            rel = "net/fabricmc/fabric-loader/" + version;
        } else if (type == LoaderType.NEOFORGE) {
            rel = "net/neoforged/neoforge/" + version;
        } else {
            rel = "net/minecraftforge/forge/" + version;
        }
        for (Path libDir : ctx.librariesDirs) {
            Path dir = libDir.resolve(rel);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.jar")) {
                for (Path ignored : ds) {
                    return true;
                }
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 版本号自然比较（字符串越大越新）
    // ------------------------------------------------------------------

    public static int compareVersionIds(String a, String b) {
        if (a == null) {
            return b == null ? 0 : -1;
        }
        if (b == null) {
            return 1;
        }
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            boolean da = Character.isDigit(ca);
            boolean db = Character.isDigit(cb);
            if (da && db) {
                int si = i;
                while (i < a.length() && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                int sj = j;
                while (j < b.length() && Character.isDigit(b.charAt(j))) {
                    j++;
                }
                String na = stripLeadingZeros(a.substring(si, i));
                String nb = stripLeadingZeros(b.substring(sj, j));
                if (na.length() != nb.length()) {
                    return Integer.compare(na.length(), nb.length());
                }
                int c = na.compareTo(nb);
                if (c != 0) {
                    return c;
                }
            } else {
                int si = i;
                while (i < a.length() && !Character.isDigit(a.charAt(i))) {
                    i++;
                }
                int sj = j;
                while (j < b.length() && !Character.isDigit(b.charAt(j))) {
                    j++;
                }
                String sa = a.substring(si, i);
                String sb = b.substring(sj, j);
                int c = sa.compareToIgnoreCase(sb);
                if (c != 0) {
                    return c;
                }
            }
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    private static String stripLeadingZeros(String s) {
        int k = 0;
        while (k < s.length() - 1 && s.charAt(k) == '0') {
            k++;
        }
        return s.substring(k);
    }
}
