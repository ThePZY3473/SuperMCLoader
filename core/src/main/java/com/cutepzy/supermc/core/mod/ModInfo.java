package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** 模组菜单/识别使用的模组信息。name/description 已按目标语言做过本地化回退。 */
public final class ModInfo {
    public final String modId;
    public final String name;
    public final String description;
    public final String version;
    public final String authors;
    public final String iconPath;
    public final LoaderType loader;
    /** 该模组支持的加载器集合；Multi 时可能有多个，Unknown 为空。 */
    public final Set<LoaderType> supportedLoaders;
    public final Path file;
    public final boolean active;
    public final boolean parsed;
    public final String reason;

    public ModInfo(String modId, String name, String description, String version, String authors,
                   String iconPath, LoaderType loader, Path file, boolean active, boolean parsed, String reason) {
        this(modId, name, description, version, authors, iconPath, loader, null, file, active, parsed, reason);
    }

    public ModInfo(String modId, String name, String description, String version, String authors,
                   String iconPath, LoaderType loader, Set<LoaderType> supportedLoaders,
                   Path file, boolean active, boolean parsed, String reason) {
        this.modId = modId == null || modId.isBlank() ? "unknown" : modId;
        this.name = name == null || name.isBlank() ? this.modId : name;
        this.description = description == null ? "" : description;
        this.version = version == null || version.isBlank() ? "?" : version;
        this.authors = authors == null ? "" : authors;
        this.iconPath = iconPath;
        this.loader = loader == null ? LoaderType.UNKNOWN : loader;
        EnumSet<LoaderType> supported = EnumSet.noneOf(LoaderType.class);
        if (supportedLoaders != null) {
            for (LoaderType t : supportedLoaders) {
                if (t != null && t.isLoader()) {
                    supported.add(t);
                }
            }
        }
        if (supported.isEmpty() && this.loader.isLoader()) {
            supported.add(this.loader);
        }
        this.supportedLoaders = Collections.unmodifiableSet(supported);
        this.file = file;
        this.active = active;
        this.parsed = parsed;
        this.reason = reason == null ? "" : reason;
    }

    public String fileName() {
        return file == null ? "" : file.getFileName().toString();
    }

    /** 返回替换 supportedLoaders 后的副本。 */
    public ModInfo withSupportedLoaders(Set<LoaderType> supported) {
        return new ModInfo(modId, name, description, version, authors, iconPath, loader, supported,
                file, active, parsed, reason);
    }

    /** 支持加载器的可读列表，例如 "Forge / NeoForge / Fabric"。 */
    public String supportedLabel() {
        StringBuilder sb = new StringBuilder();
        for (LoaderType t : LoaderType.directoryOrder()) {
            if (t.isLoader() && supportedLoaders.contains(t)) {
                if (sb.length() > 0) {
                    sb.append(" / ");
                }
                sb.append(t.displayName());
            }
        }
        return sb.toString();
    }

    /** 列表第二行显示文本：多加载器模组附带支持列表。 */
    public String loaderLabel() {
        String label = loader.displayName();
        if (loader == LoaderType.MULTI && !supportedLoaders.isEmpty()) {
            label += " (" + supportedLabel() + ")";
        }
        return label;
    }
}
