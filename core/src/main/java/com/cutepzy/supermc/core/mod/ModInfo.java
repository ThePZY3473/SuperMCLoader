package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;

import java.nio.file.Path;

/** 模组菜单/识别使用的模组信息。name/description 已按目标语言做过本地化回退。 */
public final class ModInfo {
    public final String modId;
    public final String name;
    public final String description;
    public final String version;
    public final String authors;
    public final String iconPath;
    public final LoaderType loader;
    public final Path file;
    public final boolean active;
    public final boolean parsed;
    public final String reason;

    public ModInfo(String modId, String name, String description, String version, String authors,
                   String iconPath, LoaderType loader, Path file, boolean active, boolean parsed, String reason) {
        this.modId = modId == null || modId.isBlank() ? "unknown" : modId;
        this.name = name == null || name.isBlank() ? this.modId : name;
        this.description = description == null ? "" : description;
        this.version = version == null || version.isBlank() ? "?" : version;
        this.authors = authors == null ? "" : authors;
        this.iconPath = iconPath;
        this.loader = loader == null ? LoaderType.UNKNOWN : loader;
        this.file = file;
        this.active = active;
        this.parsed = parsed;
        this.reason = reason == null ? "" : reason;
    }

    public String fileName() {
        return file == null ? "" : file.getFileName().toString();
    }
}
