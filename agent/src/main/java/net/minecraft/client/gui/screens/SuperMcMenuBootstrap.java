package net.minecraft.client.gui.screens;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * 在 TitleScreen.init() 末尾由 MenuHook 反射调用：向标题界面左上角添加 "Mods" 按钮。
 * 与 TitleScreen 同包且由游戏类加载器定义，因此可以直接访问 Screen 的 protected addRenderableWidget。
 */
public final class SuperMcMenuBootstrap {
    private SuperMcMenuBootstrap() {
    }

    public static void onTitleScreenInit(Object screenObj) {
        try {
            if (!(screenObj instanceof Screen screen)) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            Button button = Button.builder(Component.literal("模组 / Mods"), b -> mc.gui.setScreen(new SuperMcModListScreen(screen)))
                    .bounds(6, 6, 84, 20)
                    .build();
            screen.addRenderableWidget(button);
        } catch (Throwable t) {
            SuperMcUiUtil.log("向标题界面添加模组菜单按钮失败", t);
        }
    }
}
