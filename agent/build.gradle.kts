plugins {
    java
}

dependencies {
    implementation(project(":core"))
    // 仅编译期使用：运行时使用游戏/加载器自身 classpath 中的 ASM，
    // 避免把 org.objectweb.asm 打进 agent jar 导致 Fabric 等加载器报重复类错误。
    compileOnly("org.ow2.asm:asm:9.11.1")
    // 仅编译期使用：由 CI 从 Mojang 官方地址下载 26.4.1 客户端 jar（不入库）
    compileOnly(files("libs/minecraft-client-26.4.1.jar"))
    // Minecraft 类签名中出现的第三方类型（仅编译期）
    compileOnly("org.slf4j:slf4j-api:2.0.20")
    compileOnly("com.google.guava:guava:33.8.0-jre")
    compileOnly("com.google.code.gson:gson:2.15.0")
    compileOnly("org.jspecify:jspecify:1.0.1")
    compileOnly("org.joml:joml:1.10.9")
    compileOnly("com.mojang:authlib:13.0.85")
    compileOnly("com.mojang:brigadier:1.3.11")
    compileOnly("com.mojang:datafixerupper:11.0.22")
    compileOnly("it.unimi.dsi:fastutil:8.5.19")
    compileOnly("org.apache.commons:commons-lang3:3.22.0")
    compileOnly("org.lwjgl:lwjgl:3.4.3-mojang")
}

tasks.jar {
    archiveBaseName.set("supermc-agent")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "module-info.class")
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
    manifest {
        attributes(
            mapOf(
                "Premain-Class" to "com.cutepzy.supermc.agent.SuperMcAgent",
                "Can-Redefine-Classes" to "true",
                "Can-Retransform-Classes" to "true"
            )
        )
    }
}
