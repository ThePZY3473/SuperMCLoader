# SuperMCLoader

[English](README_en.md) | 中文

## 介绍

SuperMCLoader是一个Minecraft Java版的模组加载器，它将Forge、NeoForge、Fabric这三个完全不同的加载器整合到一个加载器中。本加载器目标：1、三加载器模组全兼容；2、比任何加载器都稳定！

SuperMCLoader 由 **CutePZY Team** 编写。

## 参考声明

本项目的游戏内模组菜单在交互与本地化约定上参考了 [TerraformersMC/ModMenu](https://github.com/TerraformersMC/ModMenu)（MIT 许可证，版权归其作者所有）。本项目不包含 ModMenu 的源码；菜单由 SuperMCLoader 自己的 Java agent 与界面实现提供，同时支持原版、Forge、NeoForge 与 Fabric 环境。

Minecraft 是 Mojang Studios 的商标与作品；Forge、NeoForge、Fabric 分别归其各自项目所有。本项目不包含上述项目的任何 jar，也不修改官方加载器。

详细设计与模组识别规则见 [docs/模组识别方式.md](docs/模组识别方式.md)。

## 环境要求

- Minecraft Java 版 **26.4 或 26.4.1**（首次使用前请先用启动器安装好对应的原版版本，保证 `versions/`、`libraries/` 与客户端 jar 完整；如果使用 FCL 且实例中只有带 `patches` 的整合包版本、没有 `versions/26.4` 或 `versions/26.4.1`，运行 setup 时会自动从该整合包版本补全原版基础版本）。
- Java 25（运行与构建）。
- 支持标准 `versions/`、`libraries/` 目录结构的启动器：官方启动器、HMCL、PCL2、**FCL（Fold Craft Launcher）** 等（FCL 兼容说明与 Prism/MultiMC 有限支持见下文）。

## 获取构建产物

仓库仅通过 GitHub Actions 构建与测试，不发布 Release。请在仓库的 **Actions → Build → 最近一次成功运行 → Artifacts** 下载 `supermc-jars`，解压后得到：

- `supermc-setup-1.0.0.jar`：生成 SuperMCLoader 启动入口
- `supermc-launcher-1.0.0.jar`：启动包装器
- `supermc-agent-1.0.0.jar`：游戏内模组菜单与配置界面
- `supermc-core-1.0.0.jar`：核心库（已包含在以上产物中）

## 安装与使用

### 1. 生成 SuperMCLoader 启动入口

先确认目标游戏实例的路径（`--game-dir`），例如官方启动器的 `.minecraft`、HMCL/PCL2 的游戏目录。在解压出上述 jar 的目录执行：

```bash
java -jar supermc-setup.jar --game-dir "<实例目录>" --mc-version 26.4.1
```

- `--mc-version` 可选 `26.4` 或 `26.4.1`（默认 `26.4.1`）。
- 工具会把 `supermc-launcher-1.0.0.jar` 与 `supermc-agent-1.0.0.jar` 复制到 `<libraries>/com/cutepzy/supermc/`，并在 `<versions>/` 下生成 `SuperMCLoader-<mcVersion>/SuperMCLoader-<mcVersion>.json`。
- 若自动推导的目录不对，可加 `--launcher-root <启动器根目录>`、`--versions-dir <versions 目录>`、`--libraries-dir <libraries 目录>`；如果脚本找不到同目录下的 launcher/agent jar，用 `--launcher-jar`、`--agent-jar` 指定路径。
- **FCL / 整合包实例**：FCL 会因为 `inheritsFrom` 指向的 `versions/<mcVersion>` 不存在而直接忽略 `SuperMCLoader-<mcVersion>` 版本（日志提示 `inherits from a nonexistent version`）。遇到这种布局时，setup 会扫描实例中带 `patches` 的自包含整合包版本（例如 `[26.4] Rapid Optimization`），从其 `game` patch 提取纯净的原版版本配置写入 `versions/<mcVersion>/<mcVersion>.json`，并把整合包版本目录中的客户端 jar（校验与官方 `downloads.client.sha1` 一致后）复用为 `versions/<mcVersion>/<mcVersion>.jar`。已存在的原版基础版本不会被覆盖。若实例中既没有基础版本也没有可补全的整合包版本，setup 会打印警告，此时请先用启动器安装对应的原版版本后重新运行 setup。

完成后，在启动器的版本列表中即可看到并选择 `SuperMCLoader-26.4.1`（或 `SuperMCLoader-26.4`）。

> 手动配置：如果需要在启动时覆盖目录探测结果，可在 `<gameDir>/.superloader/config.json` 写入：
>
> ```json
> {
>   "launcherRoot": "启动器根目录（可留空）",
>   "versionsDir": "versions 目录（可留空）",
>   "librariesDir": "libraries 目录（可留空）"
> }
> ```
>
> 相对路径相对于 `gameDir` 解析。

### 2. 安装三个加载器（使用官方安装器）

SuperMCLoader **不会自动下载、安装或生成 Forge / NeoForge / Fabric 的启动项**；要使用哪个加载器，请使用其官方安装器把它安装到同一个游戏实例/启动器中：

- **Fabric**：前往 <https://fabricmc.net/use/installer/> 下载 Fabric Installer，运行后在 *Minecraft Version* 选择 `26.4` 或 `26.4.1`，点击 *Install*。
- **NeoForge**：前往 <https://neoforged.net/> 下载对应 Minecraft 版本的 installer，运行后选择 *Install client*。
- **Forge**：前往 <https://files.minecraftforge.net/> 或 <https://minecraftforge.net/> 下载对应 Minecraft 版本的 installer，运行后选择 *Install client*。

安装完成后，无需为加载器单独创建 SuperMCLoader 入口：仍在启动器中选择 `SuperMCLoader-<mcVersion>` 启动，SuperMCLoader 会在启动时自动检测该实例中已安装的加载器并委托其启动。

- 只安装了一个加载器：直接交给它启动。
- 同时安装了多个加载器：优先选择 `launcher_profiles.json` 中 `lastVersionId` 指向的候选，否则选择最新的匹配版本。
- 一个加载器都没安装：按原版启动。
- 启动器目录无法自动识别时，配置 `.superloader/config.json`（见上）。
- **FCL（Fold Craft Launcher）**：FCL 通过 `mio.Wrapper` 启动游戏，并会在启动前过滤版本配置中的 `org.lwjgl` 等库、改用自带的 LWJGL 与运行时。SuperMCLoader 检测到 `mio.Wrapper` 父进程时会自动进入 FCL 兼容模式：继承父 JVM 的平台属性、代理与 `classpath` 中 FCL 注入的运行时，并在当前 JVM 内直接反射调用目标加载器主类（避免 FCL 无法执行应用私有目录中的 `java` 二进制导致 `Permission denied`）；加载器严格校验也会按 FCL 的库过滤规则识别自带 LWJGL 与平台原生库。setup 生成的入口版本会继承已安装加载器的父版本并在 `arguments.jvm` 中加入 `-javaagent`，确保 FCL 的 classpath 包含加载器库与 SuperMCLoader 菜单 agent。FCL 导入的整合包版本（如 `[26.4] Rapid Optimization`，带 `patches`、没有 `inheritsFrom`）同样会作为加载器候选被检测与委托。注意：如果 FCL 为该整合包版本开启了版本隔离，则整合包自身的 `mods/`、`config/` 在该版本目录中，而 `SuperMCLoader-<mcVersion>` 入口默认不隔离（使用 `.minecraft/` 下的 `mods/`、`config/`）；需要时可在 FCL 的版本设置中调整。
- **Prism / MultiMC**：SuperMCLoader 可读取 `instances/<实例>/mmc-pack.json` 识别组件并在菜单中展示模组，但 Prism 不生成标准 `versions/<id>/<id>.json`，因此默认无法委托其加载器启动（会按原版启动并在日志中说明）；如需完整使用，请使用标准 `versions/libraries` 布局的启动器，或参考 [docs/模组识别方式.md](docs/模组识别方式.md)。

### 3. 启动与模组管理

选择 `SuperMCLoader-<mcVersion>` 启动后：

- 游戏会照常经过启动包装器，再启动原版或已检测到的加载器；所有 `--gameDir`、账号、内存等参数都会沿用。
- `mods/` 根目录下的 `.jar` 会按模组元数据被分类收纳到 `mods/Forge/`、`mods/NeoForge/`、`mods/Fabric/`、`mods/Multi/`、`mods/Unknown/`，并加上 `.supermod` 后缀；仅在通过 SuperMCLoader 启动时执行。同时包含多个加载器元数据的通用模组归入 `mods/Multi/`，并记录其支持的加载器集合；只有 NeoForge 等加载器服务文件（如 `META-INF/services/net.neoforged.*`）的组件会按服务命名空间归入对应加载器。
- 检测到已安装的加载器时，会把该加载器对应目录里的模组放回 `mods/` 根目录并去掉 `.supermod` 后缀，保证官方加载器正常读取；`mods/Multi/` 中的多加载器模组在任一受支持的加载器启动时自动还原，否则保持收纳。
- 未安装某加载器时，其模组保持收纳，不会被其他加载器误加载；之后安装或切换加载器，再次通过 SuperMCLoader 启动即可自动整理。
- 同名同内容文件会自动去重；同名但内容不同的文件不会被覆盖，而是以 `.conflict-N` 形式重命名保留。
- 直接启动原版或其他版本时，SuperMCLoader 不参与。

运行状态与日志位于：

- `<gameDir>/.superloader/state.json`：上次检测到的加载器与版本等状态。
- `<gameDir>/.superloader/logs/supermc-YYYYMMDD.log`：按日滚动的运行日志（收纳、还原、检测、委托启动等）。

### 4. 游戏内模组菜单

通过 SuperMCLoader 启动后，**标题界面左上角**会出现 **“模组 / Mods”** 按钮（原版与加载器环境都会出现）：

- 列表显示所有模组（包括已收纳未激活的），支持搜索、滚轮滚动与刷新。
- 每个条目第一行是模组名称（按当前游戏语言本地化），**第二行是加载器名称并按加载器着色**：
  - Forge：白色
  - NeoForge：橙色
  - Fabric：淡蓝色
  - Multi：绿色（多加载器通用模组，第二行同时显示支持列表，例如 `Multi (Forge / NeoForge / Fabric)`）
  - Unknown：红色（识别不出加载器的模组）
- 点击条目进入详情：图标、名称、版本、作者、文件路径、激活/收纳状态与描述。
- 详情页的 **“配置 / Config”** 按钮：
  - 若对应加载器正在运行且模组注册了配置屏（Fabric 的 ModMenu 工厂，Forge/NeoForge 的 `IConfigScreenFactory` / `ConfigScreenFactory`），优先打开该配置屏。
  - 否则打开自研配置编辑器：按 `modid` 在 `config/` 下查找匹配的 TOML、JSON、YAML、Properties 等文件，支持修改已有键值并保存（尽量保留注释；无法解析时回退逐行编辑）；首次保存前会生成 `<文件名>.supermc.bak` 备份。

游戏内菜单由 `supermc-agent.jar` 通过 Java agent 注入实现；如果 agent 未找到或当前加载器的类加载方式不支持注入，游戏仍能正常启动与运行，只是不显示该菜单（日志中会记录原因）。

## 从源码构建

- 需要 JDK 25；仓库使用 Gradle Wrapper（首次运行会自动下载 Gradle）。
- 编译 `agent` 模块需要 Minecraft 26.4.1 客户端 jar（仅 `compileOnly`，不随仓库提交）：将它放到 `agent/libs/minecraft-client-26.4.1.jar`。
- 然后执行：

```bash
./gradlew build
```

- GitHub Actions（`.github/workflows/build.yml`）会自动完成：安装 JDK 25、从 Mojang 官方地址下载 26.4.1 客户端 jar 到 `agent/libs/`（仅用于编译）、运行全部单元测试并上传构建产物。

## 许可证与署名

- 本项目使用 [MIT 许可证](LICENSE)。
- 由 **CutePZY Team** 编写。
- 参考了 [TerraformersMC/ModMenu](https://github.com/TerraformersMC/ModMenu)（MIT 许可证），其版权声明归 ModMenu 作者所有。

---

[English README](README_en.md)
