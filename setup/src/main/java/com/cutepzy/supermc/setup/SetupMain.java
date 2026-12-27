package com.cutepzy.supermc.setup;

import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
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

        // FCL / 整合包实例常见布局：只有带 patches 的自包含 root 版本（例如 "[26.4] Rapid Optimization"），
        // 没有 versions/26.4/26.4.json。FCL 会因为 inheritsFrom 找不到 26.4 而直接忽略入口版本，
        // 因此这里先从 root 版本的 game patch 补全原版基础版本配置，并复用其已下载的客户端 jar。
        BaseEnsureResult baseResult = ensureBaseVersion(versionsDir, mcVersion);

        String versionId = "SuperMCLoader-" + mcVersion;
        Path versionDir = versionsDir.resolve(versionId);
        Files.createDirectories(versionDir);

        // FCL 只能把入口版本及其继承版本声明的库放进 classpath，且无法在 Android 上通过 ProcessBuilder
        // 创建第二个 JVM。让入口继承已安装的加载器版本（例如带 patches 的整合包 root 版本），
        // FCL 就会把原版与加载器库都放到当前 JVM 的 classpath 中，由包装器在当前 JVM 内直接调用加载器主类。
        String loaderParent = findLoaderParent(versionsDir, gameDir, mcVersion);

        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("path", LAUNCHER_GROUP_PATH + "/supermc-launcher-" + VERSION + ".jar");
        artifact.put("sha1", HashUtil.sha1(launcherTarget));
        artifact.put("size", Files.size(launcherTarget));
        // FCL 的 DownloadInfo 校验会拒绝空白 URL，并把整个 downloads.artifact 置为 null，
        // 导致 Library.getPath() 回退到标准 Maven 路径而找不到本地的扁平路径 jar。
        // 该地址仅作为非空占位；jar 由 setup 直接复制到 libraries，无需实际下载。
        artifact.put("url", "https://example.invalid/" + LAUNCHER_GROUP_PATH + "/supermc-launcher-" + VERSION + ".jar");
        Map<String, Object> downloads = new LinkedHashMap<>();
        downloads.put("artifact", artifact);
        Map<String, Object> library = new LinkedHashMap<>();
        library.put("name", "com.cutepzy.supermc:supermc-launcher:" + VERSION);
        library.put("downloads", downloads);

        Map<String, Object> supermc = new LinkedHashMap<>();
        supermc.put("mcVersion", mcVersion);
        supermc.put("agentJar", LAUNCHER_GROUP_PATH + "/supermc-agent-" + VERSION + ".jar");

        Map<String, Object> baseRaw = readJsonOrNull(versionsDir.resolve(mcVersion).resolve(mcVersion + ".json"));
        String entryType = baseRaw == null ? null : MiniJson.str(baseRaw, "type", null);
        String entryTime = baseRaw == null ? null : MiniJson.str(baseRaw, "time", null);
        String entryReleaseTime = baseRaw == null ? null : MiniJson.str(baseRaw, "releaseTime", null);
        if (entryTime == null || entryTime.isBlank()) {
            entryTime = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }
        if (entryReleaseTime == null || entryReleaseTime.isBlank()) {
            entryReleaseTime = entryTime;
        }

        Map<String, Object> loaderParentRaw = loaderParent == null ? null
                : readJsonOrNull(versionsDir.resolve(loaderParent).resolve(loaderParent + ".json"));

        // 提前把 agent 挂到入口 JVM：FCL 无法创建子 JVM，同 JVM 启动时需要在游戏类加载前注册 TitleScreen 转换器。
        List<Object> jvmArgs = new ArrayList<>();
        jvmArgs.add("-javaagent:" + agentTarget.toAbsolutePath());
        jvmArgs.add("-Dsupermc.mcVersion=" + mcVersion);
        jvmArgs.add("-Dsupermc.gameDir=" + versionDir.toAbsolutePath());
        jvmArgs.add("-Dsupermc.agentJar=" + agentTarget.toAbsolutePath());

        // FCL 对 root=true 版本只按 patches 合并（顶层字段会被忽略），且 patches 自身不会递归解析 inheritsFrom。
        // 因此入口生成自包含的 root+patches 版本：复用加载器版本的 patches，并追加最高优先级的 supermc patch，
        // 保证主类最终为 SuperMcMain、classpath 同时包含原版库与加载器库、agent 参数得以保留。
        Map<String, Object> supermcPatch = new LinkedHashMap<>();
        supermcPatch.put("id", "supermc");
        supermcPatch.put("priority", 100000);
        supermcPatch.put("mainClass", "com.cutepzy.supermc.launcher.SuperMcMain");
        supermcPatch.put("libraries", List.of(library));
        Map<String, Object> patchArgs = new LinkedHashMap<>();
        patchArgs.put("jvm", new ArrayList<>(jvmArgs));
        supermcPatch.put("arguments", patchArgs);

        List<Object> patches = new ArrayList<>();
        Map<String, Object> root;
        List<Object> parentPatches = loaderParentRaw == null ? null : MiniJson.asList(loaderParentRaw.get("patches"));
        if (parentPatches != null && !parentPatches.isEmpty()) {
            for (Object o : parentPatches) {
                Map<String, Object> p = deepCopyMap(MiniJson.asMap(o));
                if (p == null) {
                    continue;
                }
                String pid = MiniJson.str(p, "id", "");
                if (pid.equals("supermc") || pid.startsWith("resolved.")) {
                    continue;
                }
                patches.add(p);
            }
            root = deepCopyMap(loaderParentRaw);
            if (root == null) {
                root = new LinkedHashMap<>();
            }
            if (baseRaw != null) {
                for (String key : List.of("assetIndex", "assets", "downloads", "javaVersion", "logging",
                        "minimumLauncherVersion", "complianceLevel")) {
                    if (!root.containsKey(key) && baseRaw.containsKey(key)) {
                        root.put(key, deepCopy(baseRaw.get(key)));
                    }
                }
            }
        } else {
            // 父版本是标准加载器安装版本（或未找到加载器版本）：从原版基础版本 + 加载器版本构造 patches。
            Map<String, Object> gamePatch = baseRaw == null ? null : deepCopyMap(baseRaw);
            if (gamePatch != null) {
                gamePatch.put("id", "game");
                gamePatch.put("version", mcVersion);
                gamePatch.put("priority", 0);
                gamePatch.remove("inheritsFrom");
                gamePatch.remove("jar");
                patches.add(gamePatch);
            }
            root = gamePatch == null ? new LinkedHashMap<>() : deepCopyMap(gamePatch);
            root.remove("version");
            root.remove("priority");
            if (loaderParentRaw != null) {
                Map<String, Object> loaderPatch = deepCopyMap(loaderParentRaw);
                if (loaderPatch != null) {
                    loaderPatch.put("id", "loader");
                    loaderPatch.put("priority", 30000);
                    loaderPatch.remove("inheritsFrom");
                    loaderPatch.remove("jar");
                    loaderPatch.remove("patches");
                    loaderPatch.remove("root");
                    patches.add(loaderPatch);
                    String loaderMain = MiniJson.str(loaderPatch, "mainClass", null);
                    if (loaderMain != null && !loaderMain.isBlank()) {
                        root.put("mainClass", loaderMain);
                    }
                    List<Object> mergedLibs = new ArrayList<>();
                    addLibrariesUnique(mergedLibs, MiniJson.asList(root.get("libraries")));
                    addLibrariesUnique(mergedLibs, MiniJson.asList(loaderPatch.get("libraries")));
                    root.put("libraries", mergedLibs);
                    Map<String, Object> mergedArgs = mergeArguments(MiniJson.obj(root, "arguments"),
                            MiniJson.obj(loaderPatch, "arguments"));
                    if (mergedArgs != null) {
                        root.put("arguments", mergedArgs);
                    }
                }
            }
        }
        patches.add(supermcPatch);

        // 顶层字段供其他启动器及 FCL 界面展示：写入完整的库与参数，并把主类覆盖为 SuperMcMain。
        List<Object> rootLibs = new ArrayList<>();
        addLibrariesUnique(rootLibs, MiniJson.asList(root.get("libraries")));
        addLibrariesUnique(rootLibs, List.of(library));
        root.put("libraries", rootLibs);

        Map<String, Object> rootArgs = MiniJson.obj(root, "arguments");
        rootArgs = rootArgs == null ? new LinkedHashMap<>() : deepCopyMap(rootArgs);
        if (rootArgs == null) {
            rootArgs = new LinkedHashMap<>();
        }
        List<Object> topJvm = new ArrayList<>(jvmArgs);
        List<Object> existingJvm = MiniJson.asList(rootArgs.get("jvm"));
        if (existingJvm != null) {
            topJvm.addAll(deepCopyList(existingJvm));
        }
        rootArgs.put("jvm", topJvm);
        root.put("arguments", rootArgs);

        root.remove("inheritsFrom");
        root.remove("hidden");
        root.put("id", versionId);
        root.put("root", true);
        root.put("jar", mcVersion);
        root.put("type", entryType == null || entryType.isBlank() ? "release" : entryType);
        root.put("time", entryTime);
        root.put("releaseTime", entryReleaseTime);
        root.put("mainClass", "com.cutepzy.supermc.launcher.SuperMcMain");
        root.put("patches", patches);
        root.put("supermc", supermc);

        Path versionJson = versionDir.resolve(versionId + ".json");
        Files.writeString(versionJson, MiniJson.stringify(root, true) + "\n", StandardCharsets.UTF_8);

        System.out.println("SuperMCLoader 启动入口已生成：");
        System.out.println("  版本 ID : " + versionId);
        System.out.println("  版本配置: " + versionJson);
        System.out.println("  启动器库: " + launcherTarget);
        System.out.println("  Agent  : " + agentTarget);
        System.out.println("  基础版本: " + mcVersion);
        if (loaderParent != null) {
            System.out.println("  复用加载器版本: " + loaderParent + "（将其 patches 合并进入口，形成自包含 root+patches 版本）");
        }
        if (baseResult.createdJson) {
            System.out.println("  已从整合包版本 \"" + baseResult.sourceVersionId + "\" 的 game patch 补全原版基础版本配置: "
                    + versionsDir.resolve(mcVersion).resolve(mcVersion + ".json"));
        }
        if (baseResult.copiedJar) {
            System.out.println("  已复用客户端 jar: " + baseResult.jarTarget);
        }
        if (baseResult.warning != null) {
            System.out.println("警告: " + baseResult.warning);
        }
        System.out.println();
        System.out.println("下一步：在启动器中选择 \"" + versionId + "\" 启动。");
        System.out.println("安装 Forge / NeoForge / Fabric 后，再次选择该入口启动即可自动检测并委托给对应加载器；");
        System.out.println("只启动原版或其他版本时，SuperMCLoader 不参与。");
        return 0;
    }

    // ------------------------------------------------------------------
    // 加载器父版本选择（让 FCL 等启动器的 classpath 包含加载器库）
    // ------------------------------------------------------------------

    private record LoaderParentCandidate(String id, boolean preferred) {
    }

    /**
     * 在 versions/* 中寻找可作为入口 inheritsFrom 的加载器版本：
     * 支持带 patches 的自包含 root 集成包版本，以及继承当前原版版本的标准加载器安装版本。
     * 优先 launcher_profiles.json 的 lastVersionId，其次版本号较新的。
     */
    private static String findLoaderParent(Path versionsDir, Path gameDir, String mcVersion) {
        if (!Files.isDirectory(versionsDir)) {
            return null;
        }
        Set<String> preferredIds = readPreferredVersionIds(gameDir, versionsDir);
        List<LoaderParentCandidate> candidates = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(versionsDir)) {
            for (Path dir : ds) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                String id = dir.getFileName().toString();
                if (id.equals(mcVersion) || id.startsWith("SuperMCLoader")) {
                    continue;
                }
                Path json = dir.resolve(id + ".json");
                if (!Files.isRegularFile(json)) {
                    continue;
                }
                Map<String, Object> raw = readJsonOrNull(json);
                if (raw == null) {
                    continue;
                }
                if (isLoaderVersionFor(raw, versionsDir, mcVersion)) {
                    candidates.add(new LoaderParentCandidate(id, preferredIds.contains(id)));
                }
            }
        } catch (IOException e) {
            return null;
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort((a, b) -> {
            if (a.preferred != b.preferred) {
                return a.preferred ? -1 : 1;
            }
            return -compareVersionIds(a.id, b.id);
        });
        return candidates.get(0).id;
    }

    private static boolean isLoaderVersionFor(Map<String, Object> raw, Path versionsDir, String mcVersion) {
        List<Object> patches = MiniJson.asList(raw.get("patches"));
        if (patches != null && !patches.isEmpty()) {
            if (findGamePatch(raw, mcVersion) == null) {
                return false;
            }
            for (Object o : patches) {
                Map<String, Object> patch = MiniJson.asMap(o);
                if (patch == null) {
                    continue;
                }
                String pid = MiniJson.str(patch, "id", "").toLowerCase(java.util.Locale.ROOT);
                String pmain = MiniJson.str(patch, "mainClass", "");
                if (isLoaderId(pid) || isLoaderMainClass(pmain)) {
                    return true;
                }
            }
            return false;
        }
        if (!isLoaderMainClass(MiniJson.str(raw, "mainClass", ""))) {
            return false;
        }
        Set<String> seen = new java.util.HashSet<>();
        String cur = MiniJson.str(raw, "inheritsFrom", null);
        while (cur != null && !cur.isBlank() && seen.add(cur)) {
            if (cur.equals(mcVersion)) {
                return true;
            }
            Path parent = versionsDir.resolve(cur).resolve(cur + ".json");
            if (!Files.isRegularFile(parent)) {
                return false;
            }
            Map<String, Object> praw = readJsonOrNull(parent);
            if (praw == null) {
                return false;
            }
            if (findGamePatch(praw, mcVersion) != null) {
                return true;
            }
            cur = MiniJson.str(praw, "inheritsFrom", null);
        }
        return false;
    }

    private static boolean isLoaderId(String id) {
        return id.contains("fabric") || id.contains("quilt") || id.contains("forge") || id.contains("neoforge");
    }

    private static boolean isLoaderMainClass(String mainClass) {
        if (mainClass == null || mainClass.isBlank()) {
            return false;
        }
        String m = mainClass.toLowerCase(java.util.Locale.ROOT);
        return m.contains("fabricmc") || m.contains("quiltmc") || m.contains("cpw.mods")
                || m.contains("minecraftforge") || m.contains("neoforged") || m.contains("launchwrapper");
    }

    private static Set<String> readPreferredVersionIds(Path gameDir, Path versionsDir) {
        Set<String> ids = new java.util.LinkedHashSet<>();
        Path parent = versionsDir.getParent();
        Path[] files = new Path[]{
                gameDir.resolve("launcher_profiles.json"),
                parent == null ? null : parent.resolve("launcher_profiles.json")
        };
        for (Path file : files) {
            if (file == null || !Files.isRegularFile(file)) {
                continue;
            }
            Map<String, Object> root = readJsonOrNull(file);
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
        }
        return ids;
    }

    private static int compareVersionIds(String a, String b) {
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
                int c = a.substring(si, i).compareToIgnoreCase(b.substring(sj, j));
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

    // ------------------------------------------------------------------
    // 原版基础版本补全（FCL / 整合包 root 版本布局）
    // ------------------------------------------------------------------

    private record BaseCandidate(Map<String, Object> gamePatch, Path clientJar,
                                 String sourceVersionId, boolean sha1Matched) {
    }

    private static final class BaseEnsureResult {
        boolean createdJson;
        boolean copiedJar;
        String sourceVersionId;
        Path jarTarget;
        String warning;
    }

    /**
     * 确保 versions/&lt;mc&gt;/&lt;mc&gt;.json 与对应客户端 jar 可用。
     * 如果基础版本不存在，则从实例中已安装的自包含 root 版本（带 patches，且 game patch 的 version 为当前 MC 版本）
     * 提取原版配置并复制其客户端 jar。
     */
    private static BaseEnsureResult ensureBaseVersion(Path versionsDir, String mcVersion) {
        BaseEnsureResult result = new BaseEnsureResult();
        Path baseDir = versionsDir.resolve(mcVersion);
        Path baseJson = baseDir.resolve(mcVersion + ".json");

        boolean jsonOk = Files.isRegularFile(baseJson);
        Map<String, Object> existingBase = jsonOk ? readJsonOrNull(baseJson) : null;
        if (jsonOk && existingBase == null) {
            jsonOk = false; // 损坏的 json，视为不存在
        }

        String jarId = mcVersion;
        if (existingBase != null) {
            String j = MiniJson.str(existingBase, "jar", null);
            if (j != null && !j.isBlank()) {
                jarId = j;
            }
        }
        Path targetJar = versionsDir.resolve(jarId).resolve(jarId + ".jar");
        boolean jarOk = isNonEmptyFile(targetJar);
        if (jsonOk && jarOk) {
            return result;
        }

        BaseCandidate candidate = findBaseCandidate(versionsDir, mcVersion);
        if (candidate == null) {
            result.warning = "实例中缺少原版基础版本 " + mcVersion + "，且未找到带 game patch 的整合包版本可补全；"
                    + "部分启动器（如 FCL）可能不会显示该入口，请先安装 Minecraft " + mcVersion + " 后重新运行本工具";
            return result;
        }

        result.sourceVersionId = candidate.sourceVersionId;
        if (!jsonOk) {
            Map<String, Object> base = new LinkedHashMap<>(candidate.gamePatch);
            base.remove("priority");
            base.remove("version");
            base.remove("root");
            base.remove("patches");
            base.remove("supermc");
            base.remove("inheritsFrom");
            base.put("id", mcVersion);
            base.put("jar", mcVersion);
            String type = MiniJson.str(base, "type", null);
            if (type == null || type.isBlank()) {
                base.put("type", "release");
            }
            String now = OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            String time = MiniJson.str(base, "time", null);
            if (time == null || time.isBlank()) {
                base.put("time", now);
                time = now;
            }
            String releaseTime = MiniJson.str(base, "releaseTime", null);
            if (releaseTime == null || releaseTime.isBlank()) {
                base.put("releaseTime", time);
            }
            try {
                Files.createDirectories(baseDir);
                Files.writeString(baseJson, MiniJson.stringify(base, true) + "\n", StandardCharsets.UTF_8);
                result.createdJson = true;
            } catch (IOException e) {
                result.warning = "写入原版基础版本配置失败 " + baseJson + ": " + e.getMessage();
                return result;
            }
            // 新建配置固定 jar=mcVersion，因此目标 jar 回到 baseDir
            targetJar = baseDir.resolve(mcVersion + ".jar");
            jarOk = isNonEmptyFile(targetJar);
        }

        if (!jarOk) {
            try {
                copy(candidate.clientJar, targetJar);
                result.copiedJar = true;
                result.jarTarget = targetJar;
            } catch (IOException e) {
                result.warning = "复制客户端 jar 失败（" + candidate.clientJar + " → " + targetJar + "）: " + e.getMessage();
            }
        }
        if (!candidate.sha1Matched) {
            String msg = "整合包版本 \"" + candidate.sourceVersionId + "\" 的客户端 jar SHA-1 与 game patch 中 downloads.client.sha1 不一致（仍复用）";
            result.warning = result.warning == null ? msg : result.warning + "；" + msg;
        }
        return result;
    }

    /** 在 versions/* 中寻找带 game patch 且能提供客户端 jar 的 root 版本；优先 SHA-1 与官方清单匹配的。 */
    private static BaseCandidate findBaseCandidate(Path versionsDir, String mcVersion) {
        if (!Files.isDirectory(versionsDir)) {
            return null;
        }
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(versionsDir)) {
            for (Path p : ds) {
                if (Files.isDirectory(p)) {
                    dirs.add(p);
                }
            }
        } catch (IOException e) {
            return null;
        }
        dirs.sort(Comparator.comparing(p -> p.getFileName().toString()));

        BaseCandidate fallback = null;
        for (Path dir : dirs) {
            String id = dir.getFileName().toString();
            if (id.equals(mcVersion) || id.startsWith("SuperMCLoader")) {
                continue;
            }
            Path json = dir.resolve(id + ".json");
            if (!Files.isRegularFile(json)) {
                continue;
            }
            Map<String, Object> raw = readJsonOrNull(json);
            if (raw == null) {
                continue;
            }
            Map<String, Object> gamePatch = findGamePatch(raw, mcVersion);
            if (gamePatch == null) {
                continue;
            }
            String jarId = MiniJson.str(raw, "jar", id);
            if (jarId == null || jarId.isBlank()) {
                jarId = id;
            }
            Path jar = versionsDir.resolve(jarId).resolve(jarId + ".jar");
            if (!isNonEmptyFile(jar)) {
                continue;
            }
            String expectedSha1 = expectedClientSha1(gamePatch);
            boolean matched;
            if (expectedSha1 == null || expectedSha1.isBlank()) {
                matched = true;
            } else {
                try {
                    matched = HashUtil.sha1(jar).equalsIgnoreCase(expectedSha1.trim());
                } catch (IOException e) {
                    matched = false;
                }
            }
            BaseCandidate candidate = new BaseCandidate(gamePatch, jar, id, matched);
            if (matched) {
                return candidate;
            }
            if (fallback == null) {
                fallback = candidate;
            }
        }
        return fallback;
    }

    /** 从版本的 patches 中取出对应 MC 版本的 game patch（深拷贝，便于后续删改字段）。 */
    private static Map<String, Object> findGamePatch(Map<String, Object> raw, String mcVersion) {
        List<Object> patches = MiniJson.asList(raw.get("patches"));
        if (patches == null) {
            return null;
        }
        for (Object o : patches) {
            Map<String, Object> patch = MiniJson.asMap(o);
            if (patch == null) {
                continue;
            }
            String patchId = MiniJson.str(patch, "id", "");
            String patchVersion = MiniJson.str(patch, "version", "");
            if (!patchVersion.equals(mcVersion)) {
                continue;
            }
            if (!patchId.equals("game") && !patchId.equals("net.minecraft")) {
                continue;
            }
            if (MiniJson.asList(patch.get("libraries")) == null) {
                continue;
            }
            String mainClass = MiniJson.str(patch, "mainClass", "");
            if (mainClass.isBlank()) {
                continue;
            }
            Map<String, Object> copy = MiniJson.asMap(MiniJson.parse(MiniJson.stringify(patch)));
            if (copy != null) {
                return copy;
            }
        }
        return null;
    }

    private static String expectedClientSha1(Map<String, Object> gamePatch) {
        Map<String, Object> downloads = MiniJson.obj(gamePatch, "downloads");
        Map<String, Object> client = downloads == null ? null : MiniJson.obj(downloads, "client");
        return client == null ? null : MiniJson.str(client, "sha1", null);
    }

    private static Map<String, Object> readJsonOrNull(Path file) {
        try {
            return MiniJson.asMap(MiniJson.parse(Files.readString(file, StandardCharsets.UTF_8)));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Object deepCopy(Object value) {
        if (value == null) {
            return null;
        }
        return MiniJson.parse(MiniJson.stringify(value));
    }

    private static Map<String, Object> deepCopyMap(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        return MiniJson.asMap(deepCopy(value));
    }

    private static List<Object> deepCopyList(List<Object> value) {
        if (value == null) {
            return null;
        }
        return MiniJson.asList(deepCopy(value));
    }

    private static void addLibrariesUnique(List<Object> target, List<Object> source) {
        if (source == null) {
            return;
        }
        for (Object o : source) {
            Map<String, Object> lib = MiniJson.asMap(o);
            String name = lib == null ? null : MiniJson.str(lib, "name", null);
            if (name == null) {
                continue;
            }
            boolean exists = false;
            for (Object existing : target) {
                Map<String, Object> em = MiniJson.asMap(existing);
                if (em != null && name.equals(MiniJson.str(em, "name", null))) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                target.add(deepCopy(o));
            }
        }
    }

    private static Map<String, Object> mergeArguments(Map<String, Object> base, Map<String, Object> extra) {
        if (base == null && extra == null) {
            return null;
        }
        Map<String, Object> merged = base == null ? new LinkedHashMap<>() : deepCopyMap(base);
        if (merged == null) {
            merged = new LinkedHashMap<>();
        }
        if (extra != null) {
            for (String key : List.of("game", "jvm")) {
                List<Object> extraList = MiniJson.asList(extra.get(key));
                if (extraList == null) {
                    continue;
                }
                List<Object> list = MiniJson.asList(merged.get(key));
                list = list == null ? new ArrayList<>() : new ArrayList<>(list);
                list.addAll(deepCopyList(extraList));
                merged.put(key, list);
            }
        }
        return merged;
    }

    private static boolean isNonEmptyFile(Path file) {
        try {
            return Files.isRegularFile(file) && Files.size(file) > 0;
        } catch (IOException e) {
            return false;
        }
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
