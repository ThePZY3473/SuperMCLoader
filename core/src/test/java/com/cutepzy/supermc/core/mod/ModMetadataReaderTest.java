package com.cutepzy.supermc.core.mod;

import com.cutepzy.supermc.core.LoaderType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModMetadataReaderTest {
    @TempDir
    Path dir;

    @Test
    void fabricWithLocalizationAndIcon() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "fabric.jar", Map.of(
                "fabric.mod.json",
                "{\"id\":\"demo\",\"name\":\"Demo Mod\",\"description\":\"Base desc\",\"version\":\"1.2.3\","
                        + "\"authors\":[\"Alice\",{\"name\":\"Bob\"}],\"icon\":\"assets/demo/icon.png\"}",
                "assets/demo/icon.png", "png-bytes",
                "assets/demo/lang/en_us.json",
                "{\"modmenu.nameTranslation.demo\":\"Demo EN\",\"modmenu.descriptionTranslation.demo\":\"Desc EN\"}",
                "assets/demo/lang/zh_cn.json",
                "{\"modmenu.nameTranslation.demo\":\"演示模组\",\"modmenu.descriptionTranslation.demo\":\"中文描述\"}"
        ));
        ModInfo zh = ModMetadataReader.read(jar, true, "zh_CN");
        assertEquals("demo", zh.modId);
        assertEquals(LoaderType.FABRIC, zh.loader);
        assertEquals("演示模组", zh.name);
        assertEquals("中文描述", zh.description);
        assertEquals("1.2.3", zh.version);
        assertEquals("Alice, Bob", zh.authors);
        assertEquals("assets/demo/icon.png", zh.iconPath);
        assertTrue(zh.active);
        assertTrue(zh.parsed);

        ModInfo en = ModMetadataReader.read(jar, false, "en_us");
        assertEquals("Demo EN", en.name);
        assertEquals("Desc EN", en.description);
        assertFalse(en.active);

        assertArrayEquals("png-bytes".getBytes(), ModMetadataReader.readIconBytes(jar, "assets/demo/icon.png"));
    }

    @Test
    void fabricIconObjectPicksLargest() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "obj.jar", Map.of(
                "fabric.mod.json",
                "{\"id\":\"demo\",\"icon\":{\"16\":\"icon16.png\",\"64\":\"icon64.png\"}}",
                "icon16.png", "a", "icon64.png", "b"
        ));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals("icon64.png", info.iconPath);
    }

    @Test
    void forgeTomlWithMultilineDescriptionAndManifestVersion() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "forge.jar", Map.of(
                "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nImplementation-Version: 4.5.6\n",
                "META-INF/mods.toml",
                "modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"MIT\"\n"
                        + "[[mods]]\nmodId=\"forge_demo\"\ndisplayName=\"Forge Demo\"\nversion=\"${file.jarVersion}\"\n"
                        + "authors=\"Carol\"\nlogoFile=\"logo.png\"\n"
                        + "description='''第一行\n第二行'''\n"
                        + "[[dependencies.forge_demo]]\nmodId=\"forge\"\n",
                "logo.png", "x"
        ));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals(LoaderType.FORGE, info.loader);
        assertEquals("forge_demo", info.modId);
        assertEquals("Forge Demo", info.name);
        assertEquals("4.5.6", info.version);
        assertEquals("Carol", info.authors);
        assertEquals("logo.png", info.iconPath);
        assertTrue(info.description.contains("第一行"));
        assertTrue(info.description.contains("第二行"));
    }

    @Test
    void neoforgeTomlUsesIconFile() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "neo.jar", Map.of(
                "META-INF/neoforge.mods.toml",
                "[[mods]]\nmodId=\"neo_demo\"\ndisplayName=\"Neo Demo\"\nversion=\"2.0\"\n"
                        + "iconFile=\"icon.png\"\nlogoFile=\"banner.png\"\ndescription=\"Neo desc\"\n",
                "icon.png", "i", "banner.png", "b"
        ));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals(LoaderType.NEOFORGE, info.loader);
        assertEquals("icon.png", info.iconPath);
        assertEquals("Neo desc", info.description);
    }

    @Test
    void legacyMcmodInfo() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "legacy.jar", Map.of(
                "mcmod.info",
                "[{\"modid\":\"old\",\"name\":\"Old Mod\",\"description\":\"Old desc\",\"version\":\"1.0\","
                        + "\"authorList\":[\"Dave\"],\"logoFile\":\"old.png\"}]",
                "old.png", "o"
        ));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals(LoaderType.FORGE, info.loader);
        assertEquals("Old Mod", info.name);
        assertEquals("Dave", info.authors);
        assertEquals("old.png", info.iconPath);
    }

    @Test
    void multiLoaderModKeepsSupportedLoaders() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "multi.jar", Map.of(
                "fabric.mod.json", "{\"id\":\"multi_demo\",\"name\":\"Multi Demo\",\"version\":\"1.0\"}",
                "META-INF/mods.toml", "[[mods]]\nmodId=\"multi_demo\"\ndisplayName=\"Multi Demo\"\n"
        ));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals(LoaderType.MULTI, info.loader);
        assertEquals("Multi Demo", info.name);
        assertTrue(info.supportedLoaders.contains(LoaderType.FABRIC));
        assertTrue(info.supportedLoaders.contains(LoaderType.FORGE));
        assertEquals(2, info.supportedLoaders.size());
        assertTrue(info.loaderLabel().contains("Fabric"));
        assertTrue(info.loaderLabel().contains("Forge"));
    }

    @Test
    void serviceComponentIsNeoForgeFallback() throws Exception {
        Path jar = JarTestUtil.writeJar(dir, "drippyloadingscreen-earlywindow.jar", Map.of(
                "META-INF/services/net.neoforged.neoforgespi.earlywindow.GraphicsBootstrapper", "x\n"));
        ModInfo info = ModMetadataReader.read(jar, true, "en_us");
        assertEquals(LoaderType.NEOFORGE, info.loader);
        assertTrue(info.supportedLoaders.contains(LoaderType.NEOFORGE));
        assertTrue(info.name.contains("drippyloadingscreen"));
    }

    @Test
    void fallbackForBrokenJar() throws Exception {
        Path broken = JarTestUtil.writeBytes(dir, "broken_mod.jar", "not azip".getBytes());
        ModInfo info = ModMetadataReader.read(broken, false, "en_us");
        assertEquals(LoaderType.UNKNOWN, info.loader);
        assertFalse(info.parsed);
        assertTrue(info.name.contains("broken_mod"));
    }
}
