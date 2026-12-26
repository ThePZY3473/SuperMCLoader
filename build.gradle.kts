plugins {
    base
}

allprojects {
    group = "com.cutepzy.supermc"
    version = "1.0.0"
    repositories {
        mavenCentral()
        maven("https://libraries.minecraft.net/")
    }
}

subprojects {
    apply(plugin = "java")
    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(25)
    }
    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }
}
