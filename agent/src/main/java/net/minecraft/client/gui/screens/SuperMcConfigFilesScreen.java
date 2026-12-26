package net.minecraft.client.gui.screens;

import com.cutepzy.supermc.core.config.ConfigEditor;
import com.cutepzy.supermc.core.mod.ModInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 自研配置入口：列出 config/ 下按 modid 匹配到的配置文件，点击进入键值编辑。 */
public final class SuperMcConfigFilesScreen extends Screen {
    private static final int ROW_HEIGHT = 26;

    private final Screen parent;
    private final ModInfo mod;
    private final List<Path> files;
    private final Path configDir;
    private int scroll;

    public SuperMcConfigFilesScreen(Screen parent, ModInfo mod) {
        super(Component.literal("配置"));
        this.parent = parent;
        this.mod = mod;
        Path config = SuperMcUiUtil.gameDir().resolve("config");
        this.configDir = config;
        List<Path> found;
        try {
            found = ConfigEditor.findConfigFiles(SuperMcUiUtil.gameDir(), mod.modId);
        } catch (Throwable t) {
            found = new ArrayList<>();
            SuperMcUiUtil.log("查找配置文件失败", t);
        }
        this.files = found;
    }

    private int contentWidth() {
        return Math.min(Math.max(220, width - 40), 420);
    }

    private int left() {
        return (width - contentWidth()) / 2;
    }

    private int listTop() {
        return 66;
    }

    private int listBottom() {
        return height - 40;
    }

    private int visibleRows() {
        return Math.max(1, (listBottom() - listTop()) / ROW_HEIGHT);
    }

    private int maxScroll() {
        return Math.max(0, files.size() - visibleRows());
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("返回 / Back"), b -> Minecraft.getInstance().gui.setScreen(parent))
                .bounds(width / 2 - 50, height - 30, 100, 20).build());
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
        g.centeredText(font, Component.literal("配置 - " + mod.name + " [" + mod.modId + "]"), width / 2, 12, 0xFFFFFFFF);
        g.centeredText(font, Component.literal("在 config/ 下找到 " + files.size() + " 个匹配文件；保存时会自动备份为 .supermc.bak"),
                width / 2, 34, 0xFFAAAAAA);

        int l = left();
        int w = contentWidth();
        int top = listTop();
        int bottom = listBottom();
        g.fill(l, top, l + w, bottom, 0x90101010);
        g.outline(l, top, l + w, bottom, 0xFF505050);

        if (files.isEmpty()) {
            g.centeredText(font, "未找到与 modid 匹配的配置文件", width / 2, top + 24, 0xFFCCCCCC);
            g.centeredText(font, "可在 " + configDir + " 下创建 " + mod.modId + ".toml 等文件后返回重试", width / 2, top + 44, 0xFF999999);
            return;
        }

        int hovered = rowAt(g.mouseX(), g.mouseY());
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
        int visible = visibleRows();
        for (int i = 0; i < visible; i++) {
            int idx = scroll + i;
            if (idx >= files.size()) {
                break;
            }
            Path file = files.get(idx);
            int y = top + i * ROW_HEIGHT;
            if (idx == hovered) {
                g.fill(l + 1, y, l + w - 1, y + ROW_HEIGHT - 1, 0x30FFFFFF);
            }
            String rel;
            try {
                rel = configDir.relativize(file).toString().replace('\\', '/');
            } catch (RuntimeException e) {
                rel = file.getFileName().toString();
            }
            g.text(font, SuperMcUiUtil.trimToWidth(font, rel, w - 110), l + 10, y + 8, 0xFFFFFFFF);
            g.text(font, ConfigEditor.detect(file).name(), l + w - 86, y + 8, 0xFFAAAAAA);
        }
        if (files.size() > visible) {
            g.text(font, "滚轮滚动 " + (scroll + 1) + "-" + Math.min(files.size(), scroll + visible) + "/" + files.size(),
                    l, height - 25, 0xFFAAAAAA);
        }
    }

    private int rowAt(double mouseX, double mouseY) {
        if (mouseX < left() || mouseX > left() + contentWidth() || mouseY < listTop() || mouseY >= listBottom()) {
            return -1;
        }
        int row = (int) ((mouseY - listTop()) / ROW_HEIGHT);
        int idx = scroll + row;
        return idx >= 0 && idx < files.size() ? idx : -1;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            int idx = rowAt(event.x(), event.y());
            if (idx >= 0) {
                Minecraft.getInstance().gui.setScreen(new SuperMcConfigEditorScreen(this, mod, files.get(idx)));
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!files.isEmpty()) {
            scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.signum(scrollY) * 3));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }
}
