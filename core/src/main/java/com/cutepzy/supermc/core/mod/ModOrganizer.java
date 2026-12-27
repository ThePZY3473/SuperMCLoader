package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.util.HashUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 模组收纳/还原状态机。
 *
 * 启动顺序（每次通过 SuperMCLoader 启动）：
 *  1. 检测当前启动器实例中实际安装的加载器（由 launcher 的严格检测得出，可为空）
 *  2. 收纳：把 mods 根目录所有 .jar 按识别结果移入 mods/&lt;Forge|NeoForge|Fabric|Multi|Unknown&gt;
 *     并追加 .supermod 后缀；同时纠正放错子目录的模组
 *  3. 还原：对本次检测到的每个加载器，把对应子目录内 *.jar.supermod 去掉后缀移回 mods 根目录；
 *     mods/Multi 中的多加载器通用模组在任一受支持的加载器启动时还原
 *  4. 写入状态文件 &lt;gameDir&gt;/.superloader/state.json，并记录加载器变更事件
 *
 * 冲突规则：目标文件已存在且内容相同（SHA-256）则去重删除源文件；内容不同则改名追加 .conflict-N 不覆盖。
 */
public final class ModOrganizer {
    private ModOrganizer() {
    }

    public static final String SUPERLOADER_DIR = ".superloader";
    public static final String STATE_FILE_NAME = "state.json";

    public record Report(
            List<String> logs,
            Map<String, String> previousLoaders,
            Map<String, String> newLoaders,
            List<String> transitions
    ) {
    }

    public static Path stateFile(Path gameDir) {
        return gameDir.resolve(SUPERLOADER_DIR).resolve(STATE_FILE_NAME);
    }

    /** 便捷重载：只需知道加载器类型集合，版本写为空串。 */
    public static Report prepare(Path gameDir, java.util.Set<LoaderType> installed, String mcVersion) {
        Map<LoaderType, String> map = new EnumMap<>(LoaderType.class);
        for (LoaderType t : installed) {
            map.put(t, "");
        }
        return prepare(gameDir, map, mcVersion);
    }

    /**
     * 执行完整启动前整理流程。
     *
     * @param gameDir   游戏目录（包含 mods/）
     * @param installed 本次检测到的加载器及版本（版本可为 null；UNKNOWN 与 MULTI 会被忽略）
     * @param mcVersion 当前 Minecraft 版本（可空）
     */
    public static Report prepare(Path gameDir, Map<LoaderType, String> installed, String mcVersion) {
        List<String> logs = new ArrayList<>();
        List<String> transitions = new ArrayList<>();
        Path mods = gameDir.resolve("mods");
        Path stateFile = stateFile(gameDir);

        Map<String, String> previous = readPreviousLoaders(stateFile);
        Map<String, String> current = new LinkedHashMap<>();

        try {
            Files.createDirectories(mods);
        } catch (IOException e) {
            logs.add("无法创建 mods 目录: " + e.getMessage());
            return new Report(logs, previous, current, transitions);
        }

        if (installed != null) {
            for (Map.Entry<LoaderType, String> e : installed.entrySet()) {
                if (e.getKey() == null || !e.getKey().isLoader()) {
                    continue;
                }
                current.put(e.getKey().directoryName(), e.getValue() == null ? "" : e.getValue());
            }
        }

        // 1. 收纳根目录 .jar
        collectRoot(mods, logs);

        // 2. 纠正放错子目录的模组
        correctSubdirectories(mods, logs);

        // 3. 按检测到的加载器还原：单加载器模组按目录还原，Multi 模组在任一受支持的加载器启动时还原
        Set<LoaderType> activeTypes = EnumSet.noneOf(LoaderType.class);
        for (String loaderName : current.keySet()) {
            LoaderType type = LoaderType.fromDirectoryName(loaderName);
            if (type.isLoader()) {
                activeTypes.add(type);
                restore(mods, type, logs);
            }
        }
        if (!activeTypes.isEmpty()) {
            restoreMulti(mods, activeTypes, logs);
        }

        // 4. 计算加载器变更事件并写入状态
        computeTransitions(previous, current, transitions);
        writeState(stateFile, current, mcVersion, logs);
        for (String t : transitions) {
            logs.add("加载器变化: " + t);
        }
        return new Report(logs, previous, current, transitions);
    }

    // ------------------------------------------------------------------
    // 收纳
    // ------------------------------------------------------------------

    private static void collectRoot(Path mods, List<String> logs) {
        List<Path> files = listSorted(mods);
        for (Path p : files) {
            if (!Files.isRegularFile(p)) {
                continue;
            }
            String name = p.getFileName().toString();
            if (!name.endsWith(".jar")) {
                continue; // 只收纳根目录的 .jar，其它文件保持原样
            }
            ModClassifier.Result cls = ModClassifier.classify(p);
            LoaderType targetType = cls.loader();
            Path targetDir = mods.resolve(targetType.directoryName());
            Path target = targetDir.resolve(name + LoaderType.SUPERMOD_SUFFIX);
            try {
                Files.createDirectories(targetDir);
                logs.add("识别 " + name + " → " + targetType.displayName()
                        + "（" + cls.reason() + "），收纳为 " + targetType.directoryName() + "/" + target.getFileName());
                moveWithConflict(p, target, logs);
            } catch (IOException e) {
                logs.add("收纳失败 " + name + ": " + e.getMessage());
            }
        }
    }

    private static void correctSubdirectories(Path mods, List<String> logs) {
        for (LoaderType dirType : LoaderType.directoryOrder()) {
            Path dir = mods.resolve(dirType.directoryName());
            if (!Files.isDirectory(dir)) {
                continue;
            }
            for (Path p : listSorted(dir)) {
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String name = p.getFileName().toString();
                boolean isSuper = name.endsWith(".jar" + LoaderType.SUPERMOD_SUFFIX);
                boolean isJar = name.endsWith(".jar");
                if (!isSuper && !isJar) {
                    continue;
                }
                LoaderType actual = ModClassifier.classify(p).loader();
                if (actual == dirType) {
                    continue;
                }
                Path targetDir = mods.resolve(actual.directoryName());
                String targetName = isSuper ? name : name + LoaderType.SUPERMOD_SUFFIX;
                try {
                    Files.createDirectories(targetDir);
                    logs.add("纠正 " + dirType.directoryName() + "/" + name + " → "
                            + actual.directoryName() + "/" + targetName);
                    moveWithConflict(p, targetDir.resolve(targetName), logs);
                } catch (IOException e) {
                    logs.add("纠正失败 " + name + ": " + e.getMessage());
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 还原
    // ------------------------------------------------------------------

    private static void restore(Path mods, LoaderType loader, List<String> logs) {
        Path dir = mods.resolve(loader.directoryName());
        if (!Files.isDirectory(dir)) {
            return;
        }
        int restored = 0;
        for (Path p : listSorted(dir)) {
            if (!Files.isRegularFile(p)) {
                continue;
            }
            String name = p.getFileName().toString();
            if (!name.endsWith(".jar" + LoaderType.SUPERMOD_SUFFIX)) {
                continue;
            }
            String targetName = name.substring(0, name.length() - LoaderType.SUPERMOD_SUFFIX.length());
            Path target = mods.resolve(targetName);
            try {
                moveWithConflict(p, target, logs);
                restored++;
            } catch (IOException e) {
                logs.add("还原失败 " + loader.directoryName() + "/" + name + ": " + e.getMessage());
            }
        }
        logs.add("已为 " + loader.displayName() + " 还原 " + restored + " 个模组");
    }

    /**
     * 还原 mods/Multi/ 中当前加载器支持的通用模组。
     * 每次启动实时读取 jar 元数据判断支持集合，无需在状态文件中额外记录映射。
     */
    private static void restoreMulti(Path mods, Set<LoaderType> activeTypes, List<String> logs) {
        Path dir = mods.resolve(LoaderType.MULTI.directoryName());
        if (!Files.isDirectory(dir)) {
            return;
        }
        int restored = 0;
        for (Path p : listSorted(dir)) {
            if (!Files.isRegularFile(p)) {
                continue;
            }
            String name = p.getFileName().toString();
            if (!name.endsWith(".jar" + LoaderType.SUPERMOD_SUFFIX)) {
                continue;
            }
            ModClassifier.Result cls = ModClassifier.classify(p);
            boolean supported = false;
            for (LoaderType t : cls.detected()) {
                if (activeTypes.contains(t)) {
                    supported = true;
                    break;
                }
            }
            if (!supported) {
                continue;
            }
            String targetName = name.substring(0, name.length() - LoaderType.SUPERMOD_SUFFIX.length());
            try {
                moveWithConflict(p, mods.resolve(targetName), logs);
                restored++;
            } catch (IOException e) {
                logs.add("还原失败 Multi/" + name + ": " + e.getMessage());
            }
        }
        if (restored > 0) {
            logs.add("已为 Multi 还原 " + restored + " 个模组（当前加载器受支持）");
        }
    }

    // ------------------------------------------------------------------
    // 文件移动与冲突处理
    // ------------------------------------------------------------------

    private static void moveWithConflict(Path source, Path target, List<String> logs) throws IOException {
        Files.createDirectories(target.getParent());
        if (!Files.exists(target)) {
            move(source, target);
            return;
        }
        if (HashUtil.sameContent(source, target)) {
            Files.delete(source);
            logs.add("去重删除 " + source.getFileName() + "（与 " + target.getFileName() + " 内容相同）");
            return;
        }
        for (int n = 1; ; n++) {
            Path candidate = target.resolveSibling(conflictName(target.getFileName().toString(), n));
            if (!Files.exists(candidate)) {
                move(source, candidate);
                logs.add("冲突改名 " + source.getFileName() + " → " + candidate.getFileName());
                return;
            }
        }
    }

    /** foo.jar → foo.conflict-1.jar；foo.jar.supermod → foo.conflict-1.jar.supermod。 */
    public static String conflictName(String fileName, int n) {
        String suffix = ".jar" + LoaderType.SUPERMOD_SUFFIX;
        if (fileName.endsWith(suffix)) {
            String core = fileName.substring(0, fileName.length() - suffix.length());
            return core + ".conflict-" + n + suffix;
        }
        if (fileName.endsWith(".jar")) {
            String core = fileName.substring(0, fileName.length() - 4);
            return core + ".conflict-" + n + ".jar";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) {
            return fileName.substring(0, dot) + ".conflict-" + n + fileName.substring(dot);
        }
        return fileName + ".conflict-" + n;
    }

    private static void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(source, target);
        }
    }

    private static List<Path> listSorted(Path dir) {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                out.add(p);
            }
        } catch (IOException ignored) {
        }
        out.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        return out;
    }

    // ------------------------------------------------------------------
    // 状态文件
    // ------------------------------------------------------------------

    private static Map<String, String> readPreviousLoaders(Path stateFile) {
        Map<String, String> result = new LinkedHashMap<>();
        if (!Files.isRegularFile(stateFile)) {
            return result;
        }
        try {
            String text = Files.readString(stateFile, StandardCharsets.UTF_8);
            Map<String, Object> root = MiniJson.asMap(MiniJson.parse(text));
            if (root == null) {
                return result;
            }
            Map<String, Object> loaders = MiniJson.obj(root, "lastLoaders");
            if (loaders == null) {
                return result;
            }
            for (LoaderType t : LoaderType.directoryOrder()) {
                if (!t.isLoader()) {
                    continue;
                }
                Object v = loaders.get(t.directoryName());
                if (v != null) {
                    result.put(t.directoryName(), v instanceof String s ? s : String.valueOf(v));
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 状态文件损坏时按首次运行处理
        }
        return result;
    }

    private static void writeState(Path stateFile, Map<String, String> current, String mcVersion, List<String> logs) {
        try {
            Files.createDirectories(stateFile.getParent());
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("schemaVersion", 1L);
            Map<String, Object> loaders = new LinkedHashMap<>();
            for (String key : new TreeSet<>(current.keySet())) {
                loaders.put(key, current.get(key));
            }
            root.put("lastLoaders", loaders);
            root.put("lastMcVersion", mcVersion == null ? "" : mcVersion);
            root.put("lastRunTime", Instant.now().toString());
            Files.writeString(stateFile, MiniJson.stringify(root, true) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            logs.add("写入状态文件失败: " + e.getMessage());
        }
    }

    private static void computeTransitions(Map<String, String> previous, Map<String, String> current,
                                           List<String> transitions) {
        for (String key : new TreeSet<>(previous.keySet())) {
            if (!current.containsKey(key)) {
                transitions.add("移除 " + key + "（原版本 " + displayVersion(previous.get(key)) + "）");
            }
        }
        for (String key : new TreeSet<>(current.keySet())) {
            if (!previous.containsKey(key)) {
                transitions.add("新增 " + key + "（版本 " + displayVersion(current.get(key)) + "）");
            } else if (!previous.get(key).equals(current.get(key))) {
                transitions.add("变更 " + key + "：" + displayVersion(previous.get(key))
                        + " → " + displayVersion(current.get(key)));
            }
        }
    }

    private static String displayVersion(String v) {
        return v == null || v.isBlank() ? "未知" : v;
    }
}
