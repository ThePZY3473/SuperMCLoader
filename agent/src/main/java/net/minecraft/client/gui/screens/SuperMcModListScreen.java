package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.LoaderType;
import com.cutepzy.supermc.core.mod.ModInfo;
import com.cutepzy.supermc.core.mod.ModScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 模组菜单主界面（参考 ModMenu 的列表交互，针对 26.4.1 API 实现）：
 *  - 搜索框（名称 / modid / 加载器 / 文件名）
 *  - 可滚动列表：图标 + 模组名称（第一行）+ 对应加载器名称（第二行，按加载器着色）
 *  - 点击条目进入详情；底部返回与刷新
 */
public final class SuperMcModListScreen extends Screen {
    private static final int ROW_HEIGHT = 36;
    private final Screen parent;
    private List<ModInfo> allMods = new ArrayList<>();
    private List<ModInfo> filtered = new ArrayList<>();
    private EditBox searchBox;
    private int scroll;
    private int selectedIndex = -1;

    public SuperMcModListScreen(Screen parent) {
        super(Component.literal("SuperMCLoader 模组菜单"));
        this.parent = parent;
    }

    // ------------------------------------------------------------------
    // 布局
    // ------------------------------------------------------------------

    private int contentWidth() {
        return Math.min(Math.max(200, width - 40), 420);
    }

    private int left() {
        return (width - contentWidth()) / 2;
    }

    private int listTop() {
        return 62;
    }

    private int listBottom() {
        return height - 40;
    }

    private int visibleRows() {
        return Math.max(1, (listBottom() - listTop()) / ROW_HEIGHT);
    }

    @Override
    protected void init() {
        try {
            allMods = ModScanner.scan(SuperMcUiUtil.gameDir(), SuperMcUiUtil.locale());
        } catch (Throwable t) {
            allMods = new ArrayList<>();
            SuperMcUiUtil.log("扫描模组失败", t);
        }
        searchBox = new EditBox(this.font, left(), 34, contentWidth(), 20, Component.literal("搜索模组"));
        searchBox.setHint(Component.literal("搜索模组 / Search"));
        searchBox.setMaxLength(80);
        searchBox.setResponder(text -> applyFilter());
        addRenderableWidget(searchBox);

        int bottomY = height - 30;
        addRenderableWidget(Button.builder(Component.literal("返回 / Back"), b -> goBack())
                .bounds(left(), bottomY, 96, 20).build());
        addRenderableWidget(Button.builder(Component.literal("刷新 / Refresh"), b -> refresh())
                .bounds(left() + 104, bottomY, 110, 20).build());

        applyFilter();
    }

    private void refresh() {
        try {
            allMods = ModScanner.scan(SuperMcUiUtil.gameDir(), SuperMcUiUtil.locale());
        } catch (Throwable t) {
            SuperMcUiUtil.log("刷新模组列表失败", t);
        }
        applyFilter();
    }

    private void applyFilter() {
        String q = searchBox == null ? "" : searchBox.getValue().trim().toLowerCase(Locale.ROOT);
        String[] tokens = q.isEmpty() ? new String[0] : q.split("\\s+");
        List<ModInfo> out = new ArrayList<>();
        for (ModInfo m : allMods) {
            if (matches(m, tokens)) {
                out.add(m);
            }
        }
        filtered = out;
        scroll = clampScroll(scroll);
        selectedIndex = -1;
    }

    private static boolean matches(ModInfo m, String[] tokens) {
        if (tokens.length == 0) {
            return true;
        }
        String haystack = (m.name + " " + m.modId + " " + m.loader.displayName() + " " + m.supportedLabel()
                + " " + m.fileName() + " " + m.version).toLowerCase(Locale.ROOT);
        for (String t : tokens) {
            if (!haystack.contains(t)) {
                return false;
            }
        }
        return true;
    }

    private int clampScroll(int value) {
        int max = Math.max(0, filtered.size() - visibleRows());
        return Math.max(0, Math.min(value, max));
    }

    private int rowAt(double mouseX, double mouseY) {
        int l = left();
        int w = contentWidth();
        if (mouseX < l || mouseX > l + w || mouseY < listTop() || mouseY >= listBottom()) {
            return -1;
        }
        int row = (int) ((mouseY - listTop()) / ROW_HEIGHT);
        int idx = scroll + row;
        if (idx < 0 || idx >= filtered.size()) {
            return -1;
        }
        return idx;
    }

    private void goBack() {
        if (parent != null) {
            Minecraft.getInstance().gui.setScreen(parent);
        } else {
            super.onClose();
        }
    }

    @Override
    public void onClose() {
        goBack();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ------------------------------------------------------------------
    // 绘制（背景阶段：在搜索框/按钮等控件之前绘制）
    // ------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        try {
            super.extractBackground(g);
        } catch (Throwable ignored) {
        }
        g.fill(0, 0, width, height, 0xD8101010);
        g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);

        int l = left();
        int w = contentWidth();
        int top = listTop();
        int bottom = listBottom();
        g.fill(l, top, l + w, bottom, 0x90101010);
        g.outline(l, top, l + w, bottom, 0xFF505050);

        scroll = clampScroll(scroll);
        int hovered = rowAt(g.mouseX(), g.mouseY());
        int visible = visibleRows();
        for (int i = 0; i < visible; i++) {
            int idx = scroll + i;
            if (idx >= filtered.size()) {
                break;
            }
            ModInfo mod = filtered.get(idx);
            int y = top + i * ROW_HEIGHT;
            if (idx == selectedIndex) {
                g.fill(l + 1, y, l + w - 1, y + ROW_HEIGHT - 1, 0x50FFFFFF);
            } else if (idx == hovered) {
                g.fill(l + 1, y, l + w - 1, y + ROW_HEIGHT - 1, 0x30FFFFFF);
            }
            drawIcon(g, font, mod, l + 8, y + 6, 24);
            g.text(font, SuperMcUiUtil.trimToWidth(font, mod.name, w - 56), l + 40, y + 5, 0xFFFFFFFF);
            String loaderText = mod.loaderLabel() + (mod.active ? "" : " · 已收纳");
            g.text(font, SuperMcUiUtil.trimToWidth(font, loaderText, w - 56), l + 40, y + 19, mod.loader.argb());
        }
        if (filtered.isEmpty()) {
            g.centeredText(font, "没有匹配的模组 / No mods found", width / 2, top + 24, 0xFFAAAAAA);
        }

        String footer = "共 " + allMods.size() + " 个 · 显示 " + filtered.size() + " 个";
        if (filtered.size() > visible) {
            footer += " · 滚轮滚动";
        }
        footer += " · 点击查看详情";
        int footerX = l + 224;
        int footerWidth = l + w - footerX;
        if (footerWidth > 40) {
            g.text(font, SuperMcUiUtil.trimToWidth(font, footer, footerWidth), footerX, height - 25, 0xFFAAAAAA);
        }
    }

    static void drawIcon(GuiGraphicsExtractor g, Font font, ModInfo mod, int x, int y, int size) {
        Identifier icon = SuperMcIconCache.iconFor(mod);
        if (icon != null) {
            g.blit(GuiPipeline.TEXTURED, icon, x, y, 0f, 0f, size, size, 64, 64);
        } else {
            g.fill(x, y, x + size, y + size, 0xFF3A3A3A);
            String initial = mod.name.isEmpty() ? "?" : mod.name.substring(0, 1);
            g.centeredText(font, initial, x + size / 2, y + (size - 8) / 2, 0xFFFFFFFF);
        }
    }

    // ------------------------------------------------------------------
    // 输入
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            int idx = rowAt(event.x(), event.y());
            if (idx >= 0 && idx < filtered.size()) {
                selectedIndex = idx;
                Minecraft.getInstance().gui.setScreen(new SuperMcModDetailScreen(this, filtered.get(idx)));
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= left() && mouseX <= left() + contentWidth()
                && mouseY >= listTop() && mouseY <= listBottom()) {
            scroll = clampScroll(scroll - (int) Math.signum(scrollY) * 3);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }
}
