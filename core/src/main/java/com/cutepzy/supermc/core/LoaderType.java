package com.cutepzy.supermc.core;

import java.util.Arrays;
import java.util.List;

/**
 * 模组加载器分类与菜单显示颜色。
 * 颜色：Forge 白色、NeoForge 橙色（GOLD）、Fabric 淡蓝色（AQUA）、Multi 绿色、Unknown 红色。
 */
public enum LoaderType {
    FORGE("Forge", "Forge", "\u00a7f", 0xFFFFFFFF),
    NEOFORGE("NeoForge", "NeoForge", "\u00a76", 0xFFFFAA00),
    FABRIC("Fabric", "Fabric", "\u00a7b", 0xFF55FFFF),
    MULTI("Multi", "Multi", "\u00a7a", 0xFF55FF55),
    UNKNOWN("Unknown", "Unknown", "\u00a7c", 0xFFFF5555);

    /** 收纳后的模组文件名追加的后缀：foo.jar → foo.jar.supermod */
    public static final String SUPERMOD_SUFFIX = ".supermod";

    private final String displayName;
    private final String directoryName;
    private final String colorCode;
    private final int argb;

    LoaderType(String displayName, String directoryName, String colorCode, int argb) {
        this.displayName = displayName;
        this.directoryName = directoryName;
        this.colorCode = colorCode;
        this.argb = argb;
    }

    public String displayName() {
        return displayName;
    }

    public String directoryName() {
        return directoryName;
    }

    /** Minecraft 原版格式码：§f / §6 / §b / §c */
    public String colorCode() {
        return colorCode;
    }

    public int argb() {
        return argb;
    }

    public static LoaderType fromDirectoryName(String name) {
        if (name != null) {
            for (LoaderType t : values()) {
                if (t.directoryName.equalsIgnoreCase(name)) {
                    return t;
                }
            }
        }
        return UNKNOWN;
    }

    /** 是否为可直接委托启动的真实加载器（Multi 只是多加载器模组分类，不是加载器）。 */
    public boolean isLoader() {
        return this == FORGE || this == NEOFORGE || this == FABRIC;
    }

    /** 收纳目录顺序 */
    public static List<LoaderType> directoryOrder() {
        return List.of(FORGE, NEOFORGE, FABRIC, MULTI, UNKNOWN);
    }

    public static List<String> directoryNames() {
        return directoryOrder().stream().map(LoaderType::directoryName).toList();
    }
}
