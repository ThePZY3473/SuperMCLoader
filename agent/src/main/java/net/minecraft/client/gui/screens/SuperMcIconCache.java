package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.mod.ModInfo;
import com.cutepzy.supermc.core.mod.ModMetadataReader;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 模组图标缓存：从 jar 读取图标字节，缩放到 64x64 后借助原版 FaviconTexture 注册为动态纹理。
 * 26.4.1 移除了旧的 DynamicTexture，这里使用 26.4.1 的 FaviconTexture.forWorld/upload API。
 */
public final class SuperMcIconCache {
    private SuperMcIconCache() {
    }

    private static final Map<String, FaviconTexture> CACHE = new HashMap<>();
    private static final Set<String> FAILED = new HashSet<>();

    /** 返回可 blit 的纹理 Identifier；无图标或加载失败返回 null（调用方绘制占位方块）。 */
    public static Identifier iconFor(ModInfo mod) {
        if (mod == null || mod.file == null || mod.iconPath == null || mod.iconPath.isBlank()) {
            return null;
        }
        String key = mod.file + "|" + mod.iconPath;
        if (FAILED.contains(key)) {
            return null;
        }
        FaviconTexture cached = CACHE.get(key);
        if (cached != null) {
            return cached.textureLocation();
        }
        synchronized (SuperMcIconCache.class) {
            cached = CACHE.get(key);
            if (cached != null) {
                return cached.textureLocation();
            }
            if (FAILED.contains(key)) {
                return null;
            }
            try {
                byte[] bytes = ModMetadataReader.readIconBytes(mod.file, mod.iconPath);
                if (bytes == null || bytes.length == 0) {
                    FAILED.add(key);
                    return null;
                }
                NativeImage source = NativeImage.read(bytes);
                NativeImage img64;
                if (source.getWidth() == 64 && source.getHeight() == 64) {
                    img64 = source;
                } else {
                    if (source.getWidth() <= 0 || source.getHeight() <= 0) {
                        source.close();
                        FAILED.add(key);
                        return null;
                    }
                    img64 = new NativeImage(64, 64, true);
                    source.resizeSubRectTo(0, 0, source.getWidth(), source.getHeight(), img64);
                    source.close();
                }
                String safe = sanitize(mod.modId + "_" + Integer.toHexString(key.hashCode()));
                FaviconTexture favicon = FaviconTexture.forWorld(Minecraft.getInstance().getTextureManager(), safe);
                favicon.upload(img64); // 内部会关闭 img64
                CACHE.put(key, favicon);
                return favicon.textureLocation();
            } catch (Throwable t) {
                FAILED.add(key);
                SuperMcUiUtil.log("加载模组图标失败 " + mod.iconPath + "（" + mod.fileName() + "）", t);
                return null;
            }
        }
    }

    private static String sanitize(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '/') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.length() == 0 ? "icon" : sb.toString();
    }
}
