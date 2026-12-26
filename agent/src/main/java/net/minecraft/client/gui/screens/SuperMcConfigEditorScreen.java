package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.config.ConfigEditor;
import com.cutepzy.supermc.core.mod.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自研配置键值编辑器：
 *  - 列表显示 ConfigEditor 解析出的 key = value；点击条目后下方输入新值并保存
 *  - 支持 TOML / JSON / YAML / Properties（尽量保留注释），无法解析的回退为逐行 RAW 编辑
 *  - 写回前由 ConfigEditor 自动保留一次 .supermc.bak 备份
 */
public final class SuperMcConfigEditorScreen extends Screen {
    private static final int ROW_HEIGHT = 24;

    private final Screen parent;
    private final ModInfo mod;
    private final Path file;
    private final String displayName;
    private ConfigEditor.Document document;
    private List<ConfigEditor.Entry> entries = new ArrayList<>();
    private String loadError = "";
    private EditBox valueBox;
    private int scroll;
    private int selected = -1;
    private String status = "";
    private boolean statusError;

    public SuperMcConfigEditorScreen(Screen parent, ModInfo mod, Path file) {
        super(Component.literal("编辑配置"));
        this.parent = parent;
        this.mod = mod;
        this.file = file;
        String name;
        try {
            Path configDir = SuperMcUiUtil.gameDir().resolve("config");
            name = configDir.relativize(file).toString().replace('\\', '/');
        } catch (RuntimeException e) {
            name = file.getFileName().toString();
        }
        this.displayName = name;
    }

    private int contentWidth() {
        return Math.min(Math.max(230, width - 40), 420);
    }

    private int left() {
        return (width - contentWidth()) / 2;
    }

    private int listTop() {
        return 58;
    }

    private int listBottom() {
        return height - 76;
    }

    private int visibleRows() {
        return Math.max(1, (listBottom() - listTop()) / ROW_HEIGHT);
    }

    private int maxScroll() {
        return Math.max(0, entries.size() - visibleRows());
    }

    private void load() {
        try {
            document = ConfigEditor.read(file);
            entries = new ArrayList<>(document.entries());
            loadError = "";
        } catch (Throwable t) {
            document = null;
            entries = new ArrayList<>();
            loadError = "读取失败: " + t.getMessage();
            SuperMcUiUtil.log("读取配置文件失败 " + file, t);
        }
    }

    @Override
    protected void init() {
        load();
        int l = left();
        int w = contentWidth();
        valueBox = new EditBox(font, l, height - 64, w - 110, 20, Component.literal("值"));
        valueBox.setMaxLength(4096);
        valueBox.setHint(Component.literal("选中条目后在此输入新值"));
        addRenderableWidget(valueBox);
        addRenderableWidget(Button.builder(Component.literal("保存 / Save"), b -> save())
                .bounds(l + w - 104, height - 64, 104, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回 / Back"), b -> Minecraft.getInstance().gui.setScreen(parent))
                .bounds(l + w - 104, height - 36, 104, 20).build());
        if (selected >= 0 && selected < entries.size()) {
            valueBox.setValue(entries.get(selected).value());
        }
    }

    private void save() {
        if (document == null) {
            status = "当前文件无法编辑: " + loadError;
            statusError = true;
            return;
        }
        if (selected < 0 || selected >= entries.size()) {
            status = "请先在上方列表点击选择一个条目";
            statusError = true;
            return;
        }
        ConfigEditor.Entry entry = entries.get(selected);
        Map<String, String> edits = new LinkedHashMap<>();
        edits.put(entry.key(), valueBox.getValue());
        try {
            document.save(edits);
            load();
            if (selected >= entries.size()) {
                selected = entries.size() - 1;
            }
            if (selected >= 0) {
                valueBox.setValue(entries.get(selected).value());
            }
            if (selected >= 0 && !entries.isEmpty()) {
                ConfigEditor.Entry updated = entries.get(selected);
                if (!updated.value().equals(edits.get(updated.key()))) {
                    status = "已保存，但回读值与输入不一致，请检查格式或文件内容";
                    statusError = true;
                    return;
                }
            }
            status = "已保存 " + entry.key() + "（备份: " + file.getFileName() + ".supermc.bak）";
            statusError = false;
        } catch (Throwable t) {
            status = "保存失败: " + t.getMessage();
            statusError = true;
            SuperMcUiUtil.log("保存配置失败 " + file, t);
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private String formatName() {
        if (document != null) {
            return document.format().name();
        }
        return ConfigEditor.detect(file).name();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        try {
            super.extractBackground(g);
        } catch (Throwable ignored) {
        }
        g.fill(0, 0, width, height, 0xD8101010);
        g.centeredText(font, Component.literal("编辑配置 - " + displayName + " [" + formatName() + "]"), width / 2, 10, 0xFFFFFFFF);
        g.centeredText(font, Component.literal("模组: " + mod.name + "  |  滚轮滚动；点击条目后在下方输入新值并保存"), width / 2, 30, 0xFFAAAAAA);

        int l = left();
        int w = contentWidth();
        int top = listTop();
        int bottom = listBottom();
        g.fill(l, top, l + w, bottom, 0x90101010);
        g.outline(l, top, l + w, bottom, 0xFF505050);

        if (!loadError.isEmpty()) {
            g.centeredText(font, loadError, width / 2, top + 20, 0xFFFF5555);
        } else if (entries.isEmpty()) {
            g.centeredText(font, "该配置文件没有可编辑的键值条目", width / 2, top + 20, 0xFFCCCCCC);
            g.centeredText(font, "（空文件、复杂结构或没有简单键值；可在文件中写入内容后重新打开）", width / 2, top + 40, 0xFF999999);
        } else {
            int hovered = rowAt(g.mouseX(), g.mouseY());
            scroll = Math.max(0, Math.min(scroll, maxScroll()));
            int visible = visibleRows();
            for (int i = 0; i < visible; i++) {
                int idx = scroll + i;
                if (idx >= entries.size()) {
                    break;
                }
                ConfigEditor.Entry entry = entries.get(idx);
                int y = top + i * ROW_HEIGHT;
                if (idx == selected) {
                    g.fill(l + 1, y, l + w - 1, y + ROW_HEIGHT - 1, 0x50FFFF00);
                } else if (idx == hovered) {
                    g.fill(l + 1, y, l + w - 1, y + ROW_HEIGHT - 1, 0x30FFFFFF);
                }
                String value = entry.value() == null ? "" : entry.value().replace("\r", "").replace("\n", "\\n");
                String line = entry.key() + " = " + value;
                int color = idx == selected ? 0xFFFFFF80 : 0xFFFFFFFF;
                g.text(font, SuperMcUiUtil.trimToWidth(font, line, w - 20), l + 8, y + 8, color);
            }
            if (entries.size() > visible) {
                String pos = " " + (scroll + 1) + "-" + Math.min(entries.size(), scroll + visible) + "/" + entries.size() + " ";
                g.text(font, pos, l + w - font.width(pos) - 6, top + 4, 0xFFAAAAAA);
            }
        }

        String footer = status.isEmpty()
                ? "修改值后点击“保存 / Save”；保存前会保留一次 .supermc.bak 备份"
                : status;
        int footerColor = statusError ? 0xFFFF5555 : (status.isEmpty() ? 0xFFAAAAAA : 0xFF55FF55);
        g.text(font, SuperMcUiUtil.trimToWidth(font, footer, w - 114), l, height - 25, footerColor);
    }

    private int rowAt(double mouseX, double mouseY) {
        if (mouseX < left() || mouseX > left() + contentWidth() || mouseY < listTop() || mouseY >= listBottom()) {
            return -1;
        }
        int row = (int) ((mouseY - listTop()) / ROW_HEIGHT);
        int idx = scroll + row;
        return idx >= 0 && idx < entries.size() ? idx : -1;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            int idx = rowAt(event.x(), event.y());
            if (idx >= 0) {
                selected = idx;
                if (valueBox != null) {
                    valueBox.setValue(entries.get(idx).value());
                    valueBox.setFocused(true);
                }
                status = "";
                statusError = false;
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!entries.isEmpty()) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(scrollY) * 3));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }
}
