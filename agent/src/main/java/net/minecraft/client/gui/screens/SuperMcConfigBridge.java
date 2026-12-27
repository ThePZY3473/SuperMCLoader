package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.mod.ModInfo;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

/**
 * 配置入口桥：
 *  1. 若模组处于激活状态（对应加载器正在运行），优先调用加载器/模组注册的配置屏：
 *     - Fabric：ModMenu 的 "modmenu" entrypoint → ModMenuApi.getModConfigScreenFactory().create(parent)
 *     - NeoForge：IConfigScreenFactory（静态 getForMod 或 container.getCustomExtension）
 *     - Forge：ConfigScreenHandler$ConfigScreenFactory（container.getCustomExtension）
 *  2. 未注册或调用失败时回退到自研 SuperMcConfigFilesScreen。
 * 所有加载器 API 均通过反射调用，agent 不依赖任何加载器库。
 */
public final class SuperMcConfigBridge {
    private SuperMcConfigBridge() {
    }

    public static void openConfig(Screen from, ModInfo mod) {
        try {
            if (mod.active && mod.loader != LoaderType.UNKNOWN && tryLoaderScreen(from, mod)) {
                return;
            }
        } catch (Throwable t) {
            SuperMcUiUtil.log("调用加载器配置屏失败，回退到自研配置编辑器", t);
        }
        Minecraft.getInstance().gui.setScreen(new SuperMcConfigFilesScreen(from, mod));
    }

    private static boolean tryLoaderScreen(Screen from, ModInfo mod) {
        boolean multi = mod.loader == LoaderType.MULTI;
        boolean unknown = mod.loader == LoaderType.UNKNOWN;
        if (mod.loader == LoaderType.FABRIC || (multi && mod.supportedLoaders.contains(LoaderType.FABRIC))) {
            Screen screen = tryFabricModMenu(from, mod.modId);
            if (screen != null) {
                Minecraft.getInstance().gui.setScreen(screen);
                return true;
            }
        }
        if (mod.loader == LoaderType.NEOFORGE || unknown || (multi && mod.supportedLoaders.contains(LoaderType.NEOFORGE))) {
            Screen screen = tryFml(from, mod.modId,
                    "net.neoforged.fml.ModList",
                    List.of("net.neoforged.neoforge.client.gui.IConfigScreenFactory"));
            if (screen != null) {
                Minecraft.getInstance().gui.setScreen(screen);
                return true;
            }
        }
        if (mod.loader == LoaderType.FORGE || unknown || (multi && mod.supportedLoaders.contains(LoaderType.FORGE))) {
            Screen screen = tryFml(from, mod.modId,
                    "net.minecraftforge.fml.ModList",
                    List.of("net.minecraftforge.client.ConfigScreenHandler$ConfigScreenFactory",
                            "net.minecraftforge.fmlclient.ConfigGuiHandler$ConfigScreenFactory"));
            if (screen != null) {
                Minecraft.getInstance().gui.setScreen(screen);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Fabric ModMenu
    // ------------------------------------------------------------------

    private static Screen tryFabricModMenu(Screen from, String modId) {
        try {
            Class<?> fabricLoaderClass = Class.forName("net.fabricmc.loader.api.FabricLoader");
            Class<?> apiClass = Class.forName("com.terraformersmc.modmenu.api.ModMenuApi");
            Class<?> factoryClass = Class.forName("com.terraformersmc.modmenu.api.ConfigScreenFactory");
            Object loader = fabricLoaderClass.getMethod("getInstance").invoke(null);
            Object result = fabricLoaderClass
                    .getMethod("getEntrypointContainers", String.class, Class.class)
                    .invoke(loader, "modmenu", apiClass);
            if (!(result instanceof List<?> containers)) {
                return null;
            }
            for (Object container : containers) {
                Object provider = container.getClass().getMethod("getProvider").invoke(container);
                Object metadata = provider.getClass().getMethod("getMetadata").invoke(provider);
                Object id = metadata.getClass().getMethod("getId").invoke(metadata);
                if (!modId.equals(String.valueOf(id))) {
                    continue;
                }
                Object entrypoint = container.getClass().getMethod("getEntrypoint").invoke(container);
                if (entrypoint == null) {
                    continue;
                }
                Object factory;
                try {
                    factory = apiClass.getMethod("getModConfigScreenFactory").invoke(entrypoint);
                } catch (Throwable t) {
                    SuperMcUiUtil.log("读取 ModMenuApi.getModConfigScreenFactory 失败", t);
                    continue;
                }
                if (factory == null) {
                    continue;
                }
                Object screen = factoryClass.getMethod("create", Screen.class).invoke(factory, from);
                if (screen instanceof Screen s) {
                    return s;
                }
            }
        } catch (ClassNotFoundException ignored) {
            // 未安装 ModMenu 或不是 Fabric 环境
        } catch (Throwable t) {
            SuperMcUiUtil.log("调用 Fabric ModMenu 配置屏失败", t);
        }
        return null;
    }

    // ------------------------------------------------------------------
    // NeoForge / Forge
    // ------------------------------------------------------------------

    private static Screen tryFml(Screen from, String modId, String modListClassName, List<String> factoryClassNames) {
        try {
            Class<?> modListClass;
            try {
                modListClass = Class.forName(modListClassName);
            } catch (ClassNotFoundException e) {
                return null;
            }
            Object modList = modListClass.getMethod("get").invoke(null);
            Object opt = modListClass.getMethod("getModContainerById", String.class).invoke(modList, modId);
            if (!(opt instanceof Optional<?> optional) || optional.isEmpty()) {
                return null;
            }
            Object container = optional.get();
            for (String factoryClassName : factoryClassNames) {
                Class<?> factoryClass;
                try {
                    factoryClass = Class.forName(factoryClassName);
                } catch (ClassNotFoundException e) {
                    continue;
                }
                Object factory = findFactory(container, factoryClass);
                if (factory == null) {
                    continue;
                }
                Screen screen = createScreen(factory, container, from);
                if (screen != null) {
                    return screen;
                }
            }
        } catch (Throwable t) {
            SuperMcUiUtil.log("调用 " + modListClassName + " 配置屏失败", t);
        }
        return null;
    }

    private static Object findFactory(Object container, Class<?> factoryClass) {
        // NeoForge 1.21.9+：静态 IConfigScreenFactory.getForMod(IModContainer)
        for (Method m : factoryClass.getMethods()) {
            if (m.getName().equals("getForMod") && m.getParameterCount() == 1
                    && m.getParameterTypes()[0].isInstance(container)) {
                try {
                    Object r = m.invoke(null, container);
                    Object unwrapped = unwrapFactory(r, factoryClass);
                    if (unwrapped != null) {
                        return unwrapped;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        // 通用：container.getCustomExtension(Class)
        for (Method m : container.getClass().getMethods()) {
            if (m.getName().equals("getCustomExtension") && m.getParameterCount() == 1) {
                try {
                    Object r = m.invoke(container, factoryClass);
                    Object unwrapped = unwrapFactory(r, factoryClass);
                    if (unwrapped != null) {
                        return unwrapped;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    /** 兼容返回 Optional&lt;Factory&gt; 或直接返回 Factory 两种 API 形态。 */
    private static Object unwrapFactory(Object result, Class<?> factoryClass) {
        if (result instanceof Optional<?> o) {
            if (o.isEmpty()) {
                return null;
            }
            Object v = o.get();
            return factoryClass.isInstance(v) ? v : null;
        }
        return result != null && factoryClass.isInstance(result) ? result : null;
    }

    private static Screen createScreen(Object factory, Object container, Screen parent) {
        for (Method m : factory.getClass().getMethods()) {
            if (!m.getName().equals("createScreen")) {
                continue;
            }
            Class<?>[] pts = m.getParameterTypes();
            try {
                if (pts.length == 2) {
                    Class<?> p0 = pts[0];
                    Class<?> p1 = pts[1];
                    if (!p1.isAssignableFrom(Screen.class)) {
                        continue;
                    }
                    Object first;
                    if (p0.isInstance(Minecraft.getInstance())) {
                        first = Minecraft.getInstance();
                    } else if (p0.isInstance(container)) {
                        first = container;
                    } else {
                        continue;
                    }
                    try {
                        m.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                    Object result = m.invoke(factory, first, parent);
                    if (result instanceof Screen s) {
                        return s;
                    }
                } else if (pts.length == 1 && pts[0].isAssignableFrom(Screen.class)) {
                    try {
                        m.setAccessible(true);
                    } catch (Throwable ignored) {
                    }
                    Object result = m.invoke(factory, parent);
                    if (result instanceof Screen s) {
                        return s;
                    }
                }
            } catch (Throwable t) {
                SuperMcUiUtil.log("调用加载器配置屏工厂失败", t);
            }
        }
        return null;
    }
}
