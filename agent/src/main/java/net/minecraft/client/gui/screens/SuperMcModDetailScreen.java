package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.mod.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 模组详情界面：图标、名称与加载器色标、版本/作者/状态/文件、描述文本，
 * 以及 \"配置 / Config\" 与 \"返回 / Back\" 按钮。
 * 配置按钮优先调用加载器/模组注册的配置屏（Fabric ModMenu / NeoForge / Forge），
 * 否则进入自研配置编辑器。
 */
public final class SuperMcModDetailScreen extends Screen {
    private final Screen parent;
    private final ModInfo mod;
    private int scroll;

    public SuperMcModDetailScreen(Screen parent, ModInfo mod) {
        super(Component.literal(mod.name));
        this.parent = parent;
        this.mod = mod;
    }

    private int contentWidth() {
        return Math.min(Math.max(220, width - 40), 420);
    }

    private int left() {
        return (width - contentWidth()) / 2;
    }

    @Override
    protected void init() {
        int l = left();
        int w = contentWidth();
        int y = height - 30;
        addRenderableWidget(Button.builder(Component.literal("配置 / Config"), b -> SuperMcConfigBridge.openConfig(this, mod))
                .bounds(l, y, 110, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回 / Back"), b -> Minecraft.getInstance().gui.setScreen(parent))
                .bounds(l + w - 100, y, 100, 20).build());
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        try {
            super.extractBackground(g);
        } catch (Throwable ignored) {
        }
        g.fill(0, 0, width, height, 0xD8101010);
        g.centeredText(font, Component.literal("模组详情 / Mod Details"), width / 2, 12, 0xFFFFFFFF);

        int l = left();
        int w = contentWidth();
        int bodyTop = 34;
        int bodyBottom = height - 40;
        g.fill(l, bodyTop, l + w, bodyBottom, 0x70101010);
        g.outline(l, bodyTop, l + w, bodyBottom, 0xFF505050);

        // 图标
        SuperMcModListScreen.drawIcon(g, font, mod, l + 10, bodyTop + 10, 48);

        // 名称（第一行）+ 加载器（第二行按色显示）
        int textX = l + 66;
        int textW = w - 78;
        g.text(font, SuperMcUiUtil.trimToWidth(font, mod.name, textW), textX, bodyTop + 10, 0xFFFFFFFF);
        g.text(font, SuperMcUiUtil.trimToWidth(font, mod.loaderLabel(), textW), textX, bodyTop + 26, mod.loader.argb());
        String statusText = mod.active
                ? "状态: 已激活（已还原到 mods/）"
                : "状态: 已收纳（mods/" + mod.loader.directoryName() + "/）";
        g.text(font, SuperMcUiUtil.trimToWidth(font, statusText, textW), textX, bodyTop + 41, 0xFFAAAAAA);

        // 基本信息
        int y = bodyTop + 68;
        y = drawInfo(g, font, l + 10, y, w - 20, "版本 / Version", mod.version);
        y = drawInfo(g, font, l + 10, y, w - 20, "作者 / Authors", mod.authors);
        if (mod.loader == LoaderType.MULTI) {
            y = drawInfo(g, font, l + 10, y, w - 20, "支持加载器 / Supports", mod.supportedLabel());
        }
        y = drawInfo(g, font, l + 10, y, w - 20, "文件 / File", mod.fileName());
        if (mod.file != null) {
            y = drawInfo(g, font, l + 10, y, w - 20, "路径 / Path", mod.file.toString());
        }
        if (mod.modId != null && !mod.modId.isBlank()) {
            y = drawInfo(g, font, l + 10, y, w - 20, "Mod ID", mod.modId);
        }

        // 描述（可滚动）
        y += 4;
        g.text(font, "描述 / Description:", l + 10, y, 0xFFCCCCCC);
        y += font.lineHeight + 2;
        List<String> lines = SuperMcUiUtil.wrap(mod.description == null || mod.description.isBlank() ? "（无描述）" : mod.description,
                font, w - 24);
        int lineHeight = font.lineHeight + 2;
        int visible = Math.max(1, (bodyBottom - 6 - y) / lineHeight);
        int maxScroll = Math.max(0, lines.size() - visible);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        for (int i = 0; i < visible && scroll + i < lines.size(); i++) {
            g.text(font, SuperMcUiUtil.trimToWidth(font, lines.get(scroll + i), w - 20), l + 12, y + i * lineHeight, 0xFFDDDDDD);
        }
        if (lines.size() > visible) {
            g.text(font, "滚轮滚动描述 " + (scroll + 1) + "-" + Math.min(lines.size(), scroll + visible) + "/" + lines.size(),
                    l + w - 180, height - 25, 0xFFAAAAAA);
        }
        if (mod.loader == LoaderType.UNKNOWN) {
            // 仅提示，不改变任何行为
            g.text(font, "* 未识别加载器，仍已收纳到 Unknown/", l, height - 25, 0xFFFFAA55);
        }
    }

    private static int drawInfo(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font, int x, int y, int width,
                                String label, String value) {
        String text = label + ": " + (value == null || value.isBlank() ? "未知" : value);
        g.text(font, SuperMcUiUtil.trimToWidth(font, text, width), x, y, 0xFFCCCCCC);
        return y + font.lineHeight + 2;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll -= (int) Math.signum(scrollY) * 3;
        if (scroll < 0) {
            scroll = 0;
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return super.mouseClicked(event, doubleClick);
    }
}
