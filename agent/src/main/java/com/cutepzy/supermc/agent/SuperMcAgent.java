package com.cutepzy.supermc.agent;

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;

/**
 * Java agent 入口（-javaagent:supermc-agent.jar）。
 * 只注册 TitleScreen 的字节码转换器；不直接引用任何 Minecraft 类，确保在系统类加载器中可独立加载。
 */
public final class SuperMcAgent {
    private SuperMcAgent() {
    }

    public static void premain(String agentArgs, Instrumentation instrumentation) {
        try {
            try {
                var source = SuperMcAgent.class.getProtectionDomain().getCodeSource();
                if (source != null && source.getLocation() != null) {
                    MenuHook.setAgentLocation(Path.of(source.getLocation().toURI()).toString());
                }
            } catch (Exception ignored) {
            }
            instrumentation.addTransformer(new TitleScreenTransformer(), false);
            System.err.println("[SuperMCLoader] Java agent 已加载，将在标题界面注入模组菜单按钮");
        } catch (Throwable t) {
            System.err.println("[SuperMCLoader] Java agent 初始化失败: " + t);
            t.printStackTrace();
        }
    }

    /** 支持 attach 方式（调试用）。 */
    public static void agentmain(String agentArgs, Instrumentation instrumentation) {
        premain(agentArgs, instrumentation);
    }
}
