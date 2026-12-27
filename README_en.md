# SuperMCLoader

English | [中文](README.md)

## Introduction

SuperMCLoader is a mod loader for Minecraft Java Edition that integrates the three completely different loaders Forge, NeoForge and Fabric into a single loader. Goals: 1. full compatibility for mods of all three loaders; 2. more stable than any loader!

Written by **CutePZY Team**.

## Credits & Reference Notice

The in-game mod menu of this project references [TerraformersMC/ModMenu](https://github.com/TerraformersMC/ModMenu) (MIT License, copyright belongs to its authors) for interaction and localization conventions. This project does not include ModMenu's source code; the menu is implemented by SuperMCLoader's own Java agent and UI classes, and works in vanilla, Forge, NeoForge and Fabric environments.

Minecraft is a trademark and work of Mojang Studios. Forge, NeoForge and Fabric belong to their respective projects. This project does not bundle any jar from those projects and does not modify the official loaders.

See [docs/模组识别方式.md](docs/模组识别方式.md) for the full design and mod identification rules (written in Chinese).

## Requirements

- Minecraft Java Edition **26.4 or 26.4.1** (install the corresponding vanilla version with your launcher first so that `versions/`, `libraries/` and the client jar are complete; if you use FCL and the instance only contains a modpack version with `patches` but no `versions/26.4` or `versions/26.4.1`, setup automatically completes the vanilla base version from that modpack version).
- Java 25 (for running and building).
- Launchers with the standard `versions/` and `libraries/` layout: the Official Launcher, HMCL, PCL2, **FCL (Fold Craft Launcher)**, etc. (see below for FCL compatibility and the limited Prism/MultiMC support).

## Getting the Build Artifacts

This repository is built and tested on GitHub Actions only and does not publish Releases. Download the `supermc-jars` artifact from **Actions → Build → latest successful run → Artifacts**. It contains:

- `supermc-setup-1.0.0.jar`: generates the SuperMCLoader launch entry
- `supermc-launcher-1.0.0.jar`: launch wrapper
- `supermc-agent-1.0.0.jar`: in-game mod menu and config UI
- `supermc-core-1.0.0.jar`: core library (already bundled in the jars above)

## Installation & Usage

### 1. Generate the SuperMCLoader Launch Entry

Find the path of the target game instance (`--game-dir`), e.g. the Official Launcher's `.minecraft` or the HMCL/PCL2 game directory. Run the following in the directory where you extracted the jars:

```bash
java -jar supermc-setup.jar --game-dir "<instance directory>" --mc-version 26.4.1
```

- `--mc-version` accepts `26.4` or `26.4.1` (default `26.4.1`).
- The tool copies `supermc-launcher-1.0.0.jar` and `supermc-agent-1.0.0.jar` into `<libraries>/com/cutepzy/supermc/`, and creates `SuperMCLoader-<mcVersion>/SuperMCLoader-<mcVersion>.json` under `<versions>/`.
- If the auto-detected directories are wrong, pass `--launcher-root <launcher root>`, `--versions-dir <versions dir>` or `--libraries-dir <libraries dir>`. If the launcher/agent jars are not next to the setup jar, use `--launcher-jar` and `--agent-jar`.
- **FCL / modpack instances**: FCL ignores `SuperMCLoader-<mcVersion>` when the `versions/<mcVersion>` referenced by `inheritsFrom` does not exist (its log says `inherits from a nonexistent version`). In such a layout, setup scans the instance for self-contained modpack versions with `patches` (e.g. `[26.4] Rapid Optimization`), extracts the clean vanilla version configuration from the `game` patch into `versions/<mcVersion>/<mcVersion>.json`, and reuses the client jar in the modpack version directory as `versions/<mcVersion>/<mcVersion>.jar` after checking it against the official `downloads.client.sha1`. Existing vanilla base versions are never overwritten. If neither a base version nor a modpack version to complete it from exists, setup prints a warning; install the vanilla version with your launcher first and run setup again.

Afterwards, the launcher's version list will contain `SuperMCLoader-26.4.1` (or `SuperMCLoader-26.4`).

> Manual configuration: to override directory detection at launch, create `<gameDir>/.superloader/config.json`:
>
> ```json
> {
>   "launcherRoot": "launcher root (optional)",
>   "versionsDir": "versions dir (optional)",
>   "librariesDir": "libraries dir (optional)"
> }
> ```
>
> Relative paths are resolved against `gameDir`.

### 2. Install the Three Loaders (Using Official Installers)

SuperMCLoader **does not download, install, or create launch entries for Forge / NeoForge / Fabric automatically**. To use a loader, install it into the same instance/launcher with its official installer:

- **Fabric**: go to <https://fabricmc.net/use/installer/>, download the Fabric Installer, select `26.4` or `26.4.1` as *Minecraft Version*, and click *Install*.
- **NeoForge**: go to <https://neoforged.net/>, download the installer for your Minecraft version, and choose *Install client*.
- **Forge**: go to <https://files.minecraftforge.net/> or <https://minecraftforge.net/>, download the installer for your Minecraft version, and choose *Install client*.

After installation you do not need to create another SuperMCLoader entry for the loader: keep selecting `SuperMCLoader-<mcVersion>` in the launcher. SuperMCLoader automatically detects the installed loader(s) and delegates the launch to the loader.

- Only one loader installed: the launch is delegated to it.
- Multiple loaders installed: the candidate pointed to by `lastVersionId` in `launcher_profiles.json` is preferred; otherwise the newest matching version is used.
- No loader installed: the vanilla game is launched.
- If the launcher directories are not detected automatically, configure `.superloader/config.json` (see above).
- **FCL (Fold Craft Launcher)**: FCL launches the game through `mio.Wrapper` and, before launch, filters libraries such as `org.lwjgl` from the version JSON and substitutes its own bundled LWJGL/runtime. When SuperMCLoader detects a `mio.Wrapper` parent process it automatically enables FCL compatibility mode: platform properties, agents and the parent `classpath` entries injected by FCL are inherited, and the target loader main class is invoked reflectively in the current JVM (avoiding `Permission denied` when FCL cannot execute the `java` binary inside its private app directory). Strict loader validation also follows FCL's library filter when recognising the bundled LWJGL and native platform libraries. The entry version generated by setup inherits from the installed loader's parent version and adds `-javaagent` to `arguments.jvm`, so FCL's classpath includes the loader libraries and the SuperMCLoader menu agent. Modpack versions imported by FCL (e.g. `[26.4] Rapid Optimization`, self-contained with `patches` and no `inheritsFrom`) are detected and delegated like regular loader versions. Note: if FCL enables version isolation for that modpack version, its `mods/` and `config/` live in that version folder, whereas the `SuperMCLoader-<mcVersion>` entry is not isolated by default (it uses the `mods/` and `config/` under `.minecraft/`); adjust the per-version settings in FCL if needed.
- **Prism / MultiMC**: SuperMCLoader can read `instances/<instance>/mmc-pack.json` to identify components and show mods in the menu, but Prism does not create a standard `versions/<id>/<id>.json`, so delegated launching of its loaders is not available by default (the vanilla game will be launched and the reason will be logged). For full support, use a launcher with the standard `versions/libraries` layout, or see [docs/模组识别方式.md](docs/模组识别方式.md).

### 3. Launching & Mod Management

When you launch `SuperMCLoader-<mcVersion>`:

- The launch wrapper runs first and then starts vanilla or the detected loader; all original arguments (`--gameDir`, account, memory, etc.) are preserved.
- Every `.jar` directly inside `mods/` is classified by its metadata and moved into `mods/Forge/`, `mods/NeoForge/`, `mods/Fabric/`, `mods/Multi/` or `mods/Unknown/` with a `.supermod` suffix appended. This only happens when launching through SuperMCLoader. Universal mods containing metadata for multiple loaders go into `mods/Multi/` with their supported loader set recorded; components that only ship loader service files (such as `META-INF/services/net.neoforged.*`) are classified by service namespace.
- For each installed loader detected at launch, the mods in that loader's folder are moved back to the `mods/` root and the `.supermod` suffix is removed so the official loader can read them; mods in `mods/Multi/` are restored whenever any supported loader is launched and otherwise stay stored.
- Mods of loaders that are not installed stay stored away and are not loaded by other loaders; install or switch loaders later and launch SuperMCLoader again to reorganize automatically.
- Files with the same name and identical content are deduplicated; files with the same name but different content are never overwritten and are kept under a `.conflict-N` name.
- Launching the vanilla game or other versions directly does not involve SuperMCLoader.

Runtime state and logs:

- `<gameDir>/.superloader/state.json`: last detected loaders and versions.
- `<gameDir>/.superloader/logs/supermc-YYYYMMDD.log`: daily rolling log (organizing, restoring, detection, delegated launch, etc.).

### 4. In-Game Mod Menu

After launching through SuperMCLoader, a **"模组 / Mods"** button appears at the **top-left of the title screen** (in vanilla and in loader environments):

- The list shows all mods, including stored/ inactive ones, with search, mouse-wheel scrolling and refresh.
- The first line of each entry is the mod name (localized to the current game language); **the second line is the loader name, colored by loader**:
  - Forge: white
  - NeoForge: orange
  - Fabric: aqua / light blue
  - Multi: green (universal mods supporting multiple loaders; the second line also lists the supported loaders, e.g. `Multi (Forge / NeoForge / Fabric)`)
  - Unknown: red (for mods whose loader cannot be identified)
- Click an entry to open details: icon, name, version, authors, file path, active/stored status and description.
- The **"配置 / Config"** button on the details screen:
  - If the corresponding loader is running and the mod registered a config screen (Fabric's ModMenu factory, Forge/NeoForge's `IConfigScreenFactory` / `ConfigScreenFactory`), that config screen is opened first.
  - Otherwise, SuperMCLoader's built-in config editor opens: it looks for TOML, JSON, YAML, Properties and other files matching `modid` under `config/`, edits existing key-value entries and saves them (comments are preserved where possible; unparseable files fall back to line-based editing). A `<filename>.supermc.bak` backup is created before the first save.

The in-game menu is injected by `supermc-agent.jar` via a Java agent. If the agent is missing or the current loader's class loading does not support injection, the game still launches and runs normally; only the menu will be unavailable (the reason is written to the log).

## Building from Source

- Requires JDK 25; the repository uses the Gradle Wrapper (Gradle is downloaded automatically on the first run).
- Building the `agent` module requires the Minecraft 26.4.1 client jar (`compileOnly`, not committed): place it at `agent/libs/minecraft-client-26.4.1.jar`.
- Then run:

```bash
./gradlew build
```

- GitHub Actions (`.github/workflows/build.yml`) installs JDK 25, downloads the 26.4.1 client jar from Mojang's official URL into `agent/libs/` (for compilation only), runs all unit tests and uploads the build artifacts.

## License & Credits

- Licensed under the [MIT License](LICENSE).
- Written by **CutePZY Team**.
- References [TerraformersMC/ModMenu](https://github.com/TerraformersMC/ModMenu) (MIT License); copyright of ModMenu belongs to its authors.

---

[中文 README](README.md)
