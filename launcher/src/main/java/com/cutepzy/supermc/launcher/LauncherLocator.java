package com.cutepzy.supermc.launcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 从自身位置（--gameDir）推导启动器根目录、versions 目录、libraries 目录与 profiles 文件。
 * 覆盖：官方启动器、HMCL、PCL2（均为 versions/libraries 结构，可带版本隔离目录）、
 * Prism/MultiMC（instances/&lt;实例&gt;/minecraft + mmc-pack.json），以及 config.json 手动覆盖。
 */
public final class LauncherLocator {
    private LauncherLocator() {
    }

    public static final class Context {
        public final Path gameDir;
        public Path launcherRoot;
        public final List<Path> versionsDirs = new ArrayList<>();
        public final List<Path> librariesDirs = new ArrayList<>();
        public final List<Path> profilesFiles = new ArrayList<>();
        public Path prismInstanceDir;
        public Path prismRoot;
        public final List<String> notes = new ArrayList<>();
        public SuperMcConfig config;

        Context(Path gameDir) {
            this.gameDir = gameDir;
        }
    }

    public static Context locate(Path gameDir) {
        Path gd = gameDir.toAbsolutePath().normalize();
        Context ctx = new Context(gd);
        SuperMcConfig cfg = SuperMcConfig.load(gd);
        ctx.config = cfg;

        LinkedHashSet<Path> versions = new LinkedHashSet<>();
        LinkedHashSet<Path> libraries = new LinkedHashSet<>();
        LinkedHashSet<Path> profiles = new LinkedHashSet<>();

        if (cfg.launcherRoot != null) {
            ctx.launcherRoot = cfg.launcherRoot;
            ctx.notes.add("配置指定启动器根目录: " + cfg.launcherRoot);
            addIfDirectory(versions, cfg.launcherRoot.resolve("versions"), ctx, "配置根目录 versions");
            addIfDirectory(libraries, cfg.launcherRoot.resolve("libraries"), ctx, "配置根目录 libraries");
            addIfRegular(profiles, cfg.launcherRoot.resolve("launcher_profiles.json"), ctx, "配置根目录 launcher_profiles.json");
        }
        if (cfg.versionsDir != null) {
            addIfDirectory(versions, cfg.versionsDir, ctx, "配置指定 versions");
        }
        if (cfg.librariesDir != null) {
            addIfDirectory(libraries, cfg.librariesDir, ctx, "配置指定 libraries");
        }

        // 收集祖先链（最多 5 层）
        List<Path> ancestors = new ArrayList<>();
        Path cur = gd;
        for (int i = 0; i <= 4 && cur != null; i++) {
            ancestors.add(cur);
            cur = cur.getParent();
        }

        // Prism / MultiMC：寻找 mmc-pack.json
        for (Path a : ancestors) {
            if (Files.isRegularFile(a.resolve("mmc-pack.json"))) {
                ctx.prismInstanceDir = a;
                Path parent = a.getParent();
                if (parent != null && parent.getFileName() != null
                        && parent.getFileName().toString().equalsIgnoreCase("instances")) {
                    ctx.prismRoot = parent.getParent();
                } else {
                    ctx.prismRoot = parent;
                }
                break;
            }
        }
        if (ctx.prismInstanceDir != null) {
            ctx.notes.add("检测到 Prism/MultiMC 实例: " + ctx.prismInstanceDir);
            if (ctx.prismRoot != null) {
                addIfDirectory(libraries, ctx.prismRoot.resolve("libraries"), ctx, "Prism 根 libraries");
                if (ctx.launcherRoot == null) {
                    ctx.launcherRoot = ctx.prismRoot;
                }
            }
            addIfDirectory(libraries, ctx.prismInstanceDir.resolve("libraries"), ctx, "Prism 实例 libraries");
            addIfDirectory(libraries, gd.resolve("libraries"), ctx, "gameDir libraries");
            addIfDirectory(libraries, ctx.prismInstanceDir.resolve("minecraft").resolve("libraries"), ctx, "Prism .minecraft libraries");
            addIfDirectory(versions, ctx.prismRoot == null ? null : ctx.prismRoot.resolve("versions"), ctx, "Prism versions");
        }

        // 标准 versions/libraries 结构（官方、HMCL、PCL2 等）
        for (Path a : ancestors) {
            String name = a.getFileName() == null ? "" : a.getFileName().toString();
            if (name.equals("versions")) {
                addIfDirectory(versions, a, ctx, "隔离目录 versions");
                Path root = a.getParent();
                if (root != null) {
                    addIfDirectory(libraries, root.resolve("libraries"), ctx, "启动器根 libraries");
                    addIfRegular(profiles, root.resolve("launcher_profiles.json"), ctx, "启动器根 launcher_profiles.json");
                    if (ctx.launcherRoot == null) {
                        ctx.launcherRoot = root;
                    }
                }
            }
            if (Files.isDirectory(a.resolve("versions"))) {
                addIfDirectory(versions, a.resolve("versions"), ctx, "versions 目录");
                addIfDirectory(libraries, a.resolve("libraries"), ctx, "libraries 目录");
                addIfRegular(profiles, a.resolve("launcher_profiles.json"), ctx, "launcher_profiles.json");
                if (ctx.launcherRoot == null) {
                    ctx.launcherRoot = a;
                }
            }
        }

        // 兜底：即使目录暂时不存在也记录 gameDir/versions，便于报错
        if (versions.isEmpty()) {
            versions.add(gd.resolve("versions"));
            ctx.notes.add("未找到启动器 versions 目录，使用默认 " + gd.resolve("versions"));
        }
        if (libraries.isEmpty()) {
            libraries.add(gd.resolve("libraries"));
        }
        ctx.versionsDirs.addAll(versions);
        ctx.librariesDirs.addAll(libraries);
        ctx.profilesFiles.addAll(profiles);
        return ctx;
    }

    private static void addIfDirectory(LinkedHashSet<Path> set, Path dir, Context ctx, String label) {
        if (dir == null) {
            return;
        }
        Path p = dir.toAbsolutePath().normalize();
        if (Files.isDirectory(p) && set.add(p)) {
            ctx.notes.add(label + ": " + p);
        }
    }

    private static void addIfRegular(LinkedHashSet<Path> set, Path file, Context ctx, String label) {
        Path p = file.toAbsolutePath().normalize();
        if (Files.isRegularFile(p) && set.add(p)) {
            ctx.notes.add(label + ": " + p);
        }
    }
}
