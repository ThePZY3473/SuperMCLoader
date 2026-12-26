package com.cutepzy.supermc.agent;

import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;

/**
 * 由系统类加载器加载的桥接类。
 * 只使用 JDK 类型的方法签名，避免系统类加载器看不到 Minecraft 类的问题；
 * 通过游戏类加载器中的 TitleScreen 提供的 Lookup，把菜单类定义进游戏类加载器，
 * 再反射调用其中的 SuperMcMenuBootstrap.onTitleScreenInit(Object)。
 */
public final class MenuHook {
    private MenuHook() {
    }

    private static final String[] UI_CLASSES = {
            "net.minecraft.client.gui.screens.SuperMcUiUtil",
            "net.minecraft.client.gui.screens.SuperMcIconCache",
            "net.minecraft.client.gui.screens.SuperMcMenuBootstrap",
            "net.minecraft.client.gui.screens.SuperMcModListScreen",
            "net.minecraft.client.gui.screens.SuperMcModDetailScreen",
            "net.minecraft.client.gui.screens.SuperMcConfigBridge",
            "net.minecraft.client.gui.screens.SuperMcConfigFilesScreen",
            "net.minecraft.client.gui.screens.SuperMcConfigEditorScreen"
    };
    private static final String BOOTSTRAP_CLASS = "net.minecraft.client.gui.screens.SuperMcMenuBootstrap";

    private static final Object LOCK = new Object();
    private static boolean defined;
    private static boolean failed;
    private static volatile String agentLocation;

    public static void setAgentLocation(String location) {
        agentLocation = location;
    }

    public static void bootstrap(MethodHandles.Lookup lookup, Object screen) {
        try {
            ClassLoader gameLoader = lookup.lookupClass().getClassLoader();
            if (!ensureDefined(lookup, gameLoader)) {
                return;
            }
            Class<?> bootstrapClass = Class.forName(BOOTSTRAP_CLASS, true, gameLoader);
            Method method = bootstrapClass.getMethod("onTitleScreenInit", Object.class);
            method.invoke(null, screen);
        } catch (Throwable t) {
            System.err.println("[SuperMCLoader] 初始化模组菜单失败: " + t);
            t.printStackTrace();
        }
    }

    private static boolean ensureDefined(MethodHandles.Lookup lookup, ClassLoader gameLoader) {
        synchronized (LOCK) {
            if (defined) {
                return true;
            }
            if (failed) {
                return false;
            }
            try {
                for (String name : UI_CLASSES) {
                    if (isDefinedBy(gameLoader, name)) {
                        continue;
                    }
                    byte[] bytes = readClassBytes(name);
                    if (bytes == null) {
                        throw new IllegalStateException("agent jar 中找不到菜单类字节: " + name);
                    }
                    try {
                        lookup.defineClass(bytes);
                    } catch (LinkageError e) {
                        if (!isDefinedBy(gameLoader, name)) {
                            throw e;
                        }
                    }
                }
                Class.forName(BOOTSTRAP_CLASS, false, gameLoader);
                defined = true;
                return true;
            } catch (Throwable t) {
                failed = true;
                System.err.println("[SuperMCLoader] 无法在当前类加载器定义模组菜单类（该加载器可能限制了 Lookup.defineClass）；"
                        + "本次启动菜单不可用，但游戏可正常运行: " + t);
                return false;
            }
        }
    }

    private static boolean isDefinedBy(ClassLoader loader, String name) {
        try {
            Class<?> c = Class.forName(name, false, loader);
            return c.getClassLoader() == loader;
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] readClassBytes(String name) throws IOException {
        String res = name.replace('.', '/') + ".class";
        ClassLoader cl = MenuHook.class.getClassLoader();
        try (InputStream in = cl != null ? cl.getResourceAsStream(res) : ClassLoader.getSystemResourceAsStream(res)) {
            if (in == null) {
                return null;
            }
            return in.readAllBytes();
        }
    }
}
