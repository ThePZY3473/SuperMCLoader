package com.cutepzy.supermc.launcher;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.json.MiniJson;
import com.cutepzy.supermc.core.mod.ModOrganizer;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SuperMCLoader 启动包装器入口。
 *
 * 流程：读取 --gameDir/--version → 定位启动器目录 → 严格检测已安装加载器 →
 * 整理 mods（收纳全部 .jar，再还原本次检测到的加载器对应模组）→ 写状态 →
 * 子进程委托给官方加载器（或未检测到加载器时按原版启动，并尽力注入 Java agent 模组菜单）。
 */
public final class SuperMcMain {
    private SuperMcMain() {
    }

    public static final String VERSION_PREFIX = "SuperMCLoader-";
    public static final String VERSION = "1.0.0";

    public static void main(String[] args) {
        int code = run(args);
        System.exit(code);
    }

    public static int run(String[] args) {
        List<String> argList = new ArrayList<>(Arrays.asList(args));
        Path gameDir = Path.of("").toAbsolutePath().normalize();
        String gd = argValue(argList, "--gameDir");
        if (gd != null && !gd.isBlank()) {
            gameDir = Path.of(gd).toAbsolutePath().normalize();
        }
        String versionId = argValue(argList, "--version");

        try (RunLog log = RunLog.open(gameDir.resolve(".superloader").resolve("logs"), "launcher")) {
            log.info("SuperMCLoader " + VERSION + " 启动包装器");
            log.info("gameDir=" + gameDir + "，--version=" + versionId);

            LauncherLocator.Context ctx = LauncherLocator.locate(gameDir);
            for (String note : ctx.notes) {
                log.info("[locate] " + note);
            }

            String mcVersion = System.getProperty("supermc.mcVersion");
            if (mcVersion == null || mcVersion.isBlank() || mcVersion.equals("null")) {
                mcVersion = inferMcVersion(versionId, ctx);
            }
            if (mcVersion != null && !mcVersion.isBlank()) {
                log.info("当前实例 Minecraft 版本: " + mcVersion);
            } else {
                log.info("无法确定当前实例的 Minecraft 版本，将在支持的版本 " + LoaderDetector.SUPPORTED_MC + " 中检测");
            }

            Optional<LoaderDetector.DetectedLoader> detectedOpt = LoaderDetector.detect(ctx, mcVersion, log::info);
            LoaderDetector.DetectedLoader detected = detectedOpt.orElse(null);
            LoaderDetector.DetectedLoader launchable =
                    detected != null && detected.launchable() ? detected : null;

            Map<LoaderType, String> installed = new LinkedHashMap<>();
            if (launchable != null) {
                installed.put(launchable.loader(), launchable.loaderVersion());
            }
            // 注意：若检测到加载器但无法委托（例如 Prism 布局），则不还原其模组，避免原版加载崩溃
            ModOrganizer.Report report = ModOrganizer.prepare(gameDir, installed, mcVersion);
            for (String line : report.logs()) {
                log.info("[mods] " + line);
            }

            boolean delegating = launchable != null;
            Path targetJson;
            Path versionsDir;
            if (delegating) {
                targetJson = launchable.versionJson();
                versionsDir = targetJson.getParent().getParent();
                log.info("检测到已安装加载器: " + launchable.loader().displayName() + " " + launchable.loaderVersion()
                        + "（版本配置 " + targetJson + "），将委托其启动");
            } else {
                Path vanilla = findVanillaConfig(ctx, mcVersion);
                if (vanilla == null) {
                    log.info("未找到原版版本配置（Minecraft " + mcVersion + "），无法启动");
                    return 1;
                }
                targetJson = vanilla;
                versionsDir = vanilla.getParent().getParent();
                log.info("按原版启动（版本配置 " + vanilla + "）");
            }

            VersionConfig targetConfig = VersionConfig.load(targetJson);
            VersionConfig.ResolvedVersion target = targetConfig.resolve(versionsDir);
            Path agentJar = locateAgentJar(ctx, log);

            String loaderLabel = delegating
                    ? launchable.loader().displayName() + " " + launchable.loaderVersion()
                    : "Vanilla";
            if (ProcessLauncher.isMioWrappedParent()) {
                // FCL 在 Android 上通过 JLI_Launch 在应用进程内运行 JVM，应用私有目录中的 java 二进制
                // 因 SELinux/exec 限制无法再次启动子进程（Permission denied）。改为在当前 JVM 中直接调用
                // 目标主类；入口版本（setup 时已继承加载器版本）的库由 FCL 放入了当前 classpath。
                int code = launchInCurrentJvm(target, gameDir, argList, loaderLabel, agentJar, log);
                log.info("游戏退出码: " + code);
                return code;
            }
            List<String> command = ProcessLauncher.buildCommand(target, ctx.librariesDirs, gameDir, argList,
                    agentJar, loaderLabel, log::info);
            int code = ProcessLauncher.launch(command, gameDir, log::info);
            log.info("子进程退出码: " + code);
            return code;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println("启动被中断: " + e.getMessage());
            return 130;
        } catch (Throwable t) {
            System.err.println("SuperMCLoader 启动失败: " + t);
            t.printStackTrace();
            return 1;
        }
    }

    // ------------------------------------------------------------------
    // 同 JVM 启动（FCL）
    // ------------------------------------------------------------------

    private static int launchInCurrentJvm(VersionConfig.ResolvedVersion target, Path gameDir,
                                          List<String> originalArgs, String loaderLabel,
                                          Path agentJar, RunLog log) {
        System.setProperty("supermc.gameDir", gameDir.toAbsolutePath().toString());
        if (target.mcVersion != null && !target.mcVersion.isBlank()) {
            System.setProperty("supermc.mcVersion", target.mcVersion);
        }
        System.setProperty("supermc.loader", loaderLabel);
        System.setProperty("supermc.launcherVersion", VERSION);
        if (agentJar != null) {
            System.setProperty("supermc.agentJar", agentJar.toAbsolutePath().toString());
        }

        String mainClass = target.mainClass;
        if (mainClass == null || mainClass.isBlank()) {
            mainClass = "net.minecraft.client.main.Main";
        }
        List<String> gameArgs = new ArrayList<>(originalArgs);
        int versionIndex = gameArgs.indexOf("--version");
        if (versionIndex >= 0 && versionIndex + 1 < gameArgs.size()) {
            gameArgs.set(versionIndex + 1, target.topId);
        } else {
            gameArgs.add("--version");
            gameArgs.add(target.topId);
        }

        log.info("FCL 环境：在当前 JVM 内直接启动 " + mainClass + "（不创建子进程）");
        try {
            Class<?> main = Class.forName(mainClass, true, SuperMcMain.class.getClassLoader());
            var method = main.getMethod("main", String[].class);
            method.setAccessible(true);
            method.invoke(null, (Object) gameArgs.toArray(new String[0]));
            return 0;
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.info("目标主类异常退出: " + cause);
            cause.printStackTrace();
            return 1;
        } catch (Throwable t) {
            log.info("在当前 JVM 中启动失败: " + t);
            t.printStackTrace();
            return 1;
        }
    }

    // ------------------------------------------------------------------
    // 版本/路径辅助
    // ------------------------------------------------------------------

    private static String inferMcVersion(String versionId, LauncherLocator.Context ctx) {
        if (versionId != null) {
            if (versionId.startsWith(VERSION_PREFIX)) {
                String v = versionId.substring(VERSION_PREFIX.length());
                if (!v.isBlank()) {
                    return v;
                }
            }
            for (Path versionsDir : ctx.versionsDirs) {
                Path json = versionsDir.resolve(versionId).resolve(versionId + ".json");
                if (!Files.isRegularFile(json)) {
                    continue;
                }
                try {
                    Map<String, Object> root = MiniJson.asMap(MiniJson.parse(Files.readString(json, StandardCharsets.UTF_8)));
                    if (root == null) {
                        continue;
                    }
                    Map<String, Object> supermc = MiniJson.obj(root, "supermc");
                    if (supermc != null) {
                        String v = MiniJson.str(supermc, "mcVersion", null);
                        if (v != null && !v.isBlank()) {
                            return v;
                        }
                    }
                    String inherits = MiniJson.str(root, "inheritsFrom", null);
                    if (inherits != null && !inherits.isBlank() && Character.isDigit(inherits.charAt(0))) {
                        return inherits;
                    }
                } catch (IOException | RuntimeException ignored) {
                }
            }
        }
        return null;
    }

    private static Path findVanillaConfig(LauncherLocator.Context ctx, String mcVersion) {
        if (mcVersion == null || mcVersion.isBlank()) {
            return null;
        }
        for (Path versionsDir : ctx.versionsDirs) {
            Path json = versionsDir.resolve(mcVersion).resolve(mcVersion + ".json");
            if (Files.isRegularFile(json)) {
                return json;
            }
        }
        return null;
    }

    private static Path locateAgentJar(LauncherLocator.Context ctx, RunLog log) {
        String prop = System.getProperty("supermc.agentJar");
        if (prop != null && !prop.isBlank()) {
            Path p = Path.of(prop).toAbsolutePath().normalize();
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        // 1. 与 launcher jar 同目录的 supermc-agent*.jar
        try {
            var source = SuperMcMain.class.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                URI uri = source.getLocation().toURI();
                Path self = Path.of(uri).toAbsolutePath().normalize();
                Path dir = Files.isDirectory(self) ? self : self.getParent();
                if (dir != null && Files.isDirectory(dir)) {
                    try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "supermc-agent*.jar")) {
                        for (Path p : ds) {
                            if (Files.isRegularFile(p) && !p.getFileName().toString().contains("original")) {
                                return p;
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        // 2. libraries/com/cutepzy/supermc/ 下的 agent jar
        for (Path libDir : ctx.librariesDirs) {
            Path dir = libDir.resolve("com").resolve("cutepzy").resolve("supermc");
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "supermc-agent*.jar")) {
                for (Path p : ds) {
                    if (Files.isRegularFile(p)) {
                        return p;
                    }
                }
            } catch (IOException ignored) {
            }
        }
        log.info("未找到 supermc-agent jar，本次启动将不显示模组菜单（收纳/还原与委托启动仍正常）");
        return null;
    }

    private static String argValue(List<String> args, String key) {
        int i = args.indexOf(key);
        if (i >= 0 && i + 1 < args.size()) {
            return args.get(i + 1);
        }
        return null;
    }
}
