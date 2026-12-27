package com.cutepzy.supermc.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * 在 net.minecraft.client.gui.screens.TitleScreen#init()V 的每个 RETURN 之前插入：
 *
 *   MethodHandles.lookup()
 *   aload_0                          // TitleScreen 实例（作为 Object 传递）
 *   invokestatic com/cutepzy/supermc/agent/MenuHook.bootstrap(MethodHandles.Lookup, Object)V
 *
 * MenuHook 的方法描述符只包含 JDK 类型，因此无论 Minecraft 类由系统类加载器还是
 * 模组加载器的自定义类加载器加载，都能解析到同一个 MenuHook 类；随后 MenuHook
 * 利用传入的 Lookup 在游戏类加载器中定义菜单类（net.minecraft.client.gui.screens.SuperMc*）。
 */
public final class TitleScreenTransformer implements ClassFileTransformer {
    private static final String TARGET_INTERNAL = "net/minecraft/client/gui/screens/TitleScreen";
    private static final String HOOK_INTERNAL = "com/cutepzy/supermc/agent/MenuHook";

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (!TARGET_INTERNAL.equals(className)) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(classfileBuffer);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                                 String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (!"init".equals(name) || !"()V".equals(descriptor)) {
                        return mv;
                    }
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == Opcodes.RETURN) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/invoke/MethodHandles", "lookup",
                                        "()Ljava/lang/invoke/MethodHandles$Lookup;", false);
                                super.visitVarInsn(Opcodes.ALOAD, 0);
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOK_INTERNAL, "bootstrap",
                                        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/Object;)V", false);
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
            };
            reader.accept(visitor, 0);
            System.err.println("[SuperMCLoader] 已向 TitleScreen.init() 注入模组菜单钩子");
            return writer.toByteArray();
        } catch (Throwable t) {
            System.err.println("[SuperMCLoader] 转换 TitleScreen 失败，菜单将不可用: " + t);
            t.printStackTrace();
            return null;
        }
    }
}
