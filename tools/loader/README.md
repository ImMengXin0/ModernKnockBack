# ModernKnockBack Loader

## 插件模式（推荐）

[下载 ModernKnockBack-Loader.jar](https://raw.githubusercontent.com/ImMengXin0/ModernKnockBack/refs/heads/feature/plugins-autoloader/tools/loader/dist/ModernKnockBack-Loader.jar) · [校验文件](dist/SHA256SUMS.txt)

1. 停服，将这一个 JAR 放在 `plugins/`。首次使用不需要下载本体、创建配置或改启动命令。
2. 正常启动。Loader 从本项目的 GitHub Releases 获取最新稳定版，校验后在世界加载前注册本体，由 Paper 在世界加载后启用。启动后执行 `/kb status` 查看真实版本。
3. 每次完整启动都会检查更新，同版不重复下载。更新的是 ModernKnockBack 本体，Loader 自身需手动换包。首次安装需要能访问 GitHub 及其发布文件服务器。

适用于 Java 21+，已在 Paper、ASPaper 1.21.11 测试。不要热加载。若从其他方式迁移，先备份并移出 `plugins/`、`plugins/update/` 内独立的本体 JAR，保留原配置，并取消旧的启动前命令。发现已有本体时，Loader 会停止接管，不覆盖它。

**兼容性：** Paper 在 Loader 启用前就已处理其他插件的硬依赖。依赖 `ModernKnockBack` 或 `ModernKnockBack-SHAPSHOT` 的插件可能无法加载。如需提前参与依赖排序，使用下方命令行模式或直接安装本体，二者都不要同时安装插件版 Loader。

### 更新和回退

- 本体缓存放在 `plugins/ModernKnockBackLoader/runtime/`，不放在 `plugins/` 顶层。原有游戏配置仍由 ModernKnockBack 管理。
- `active.properties` 只在本体成功启用后写入。更新源不可用时，只使用摘要、版本、入口和通道均匹配的已确认本体。首次下载失败时不会启用击退插件。
- 新版未成功启用时不会在运行中切换插件。有上一份可用版本时，下次启动会跳过失败的同一份更新并使用旧版；更新的发布包仍会尝试。排查后可在停服状态下备份并移出 `pending.properties`，再启动重试。
- 手动回退时，先停服并备份，将 Loader 移出 `plugins/`，核对 `previous.properties` 中的版本与摘要，将对应的 `core-<摘要>.jar` 复制到 `plugins/ModernKnockBack.jar`，改用手动安装。不要混用两套安装方式。

## 构建官方发布包

在主项目根目录执行 `mvn -Ploader clean verify`，使用 `target/loader/` 下的本体 JAR 生成发布校验文件。Loader 1.1.0 会将 `plugin.yml` 的纯数字版本与 GitHub 标签 `vX.Y.Z` 核对，文件名仍为 `ModernKnockBack-X.Y.Z-SHAPSHOT.jar`。普通 `mvn clean verify` 生成手动安装包，插件版本包含 `-SHAPSHOT` 后缀。

## 启动前命令行模式

保留给需要提前安装本体的环境。此模式将 Loader 放在 `plugins/` **之外**，在服务端未运行时调用，先创建 `plugins/` 目录。也可以在 `tools/loader` 运行 `mvn package` 自行构建，产物为 `target/ModernKnockBack-Loader.jar`。

```bat
chcp 65001 >nul
java -jar ModernKnockBack-Loader.jar --server . --lang zh --color
if errorlevel 1 exit /b 1
rem 原有启动命令放在这里
```

- `--check`：只检查版本，不下载或替换插件；仍在 .modernkb-loader 创建进程锁。
- `--cache <目录>`：可选的共享缓存。相同 SHA-256 的 JAR 只下载一次，元数据每次启动重新检查。请只允许受信任的维护账号写入发布目录。
- `--lang en|zh`：通用版默认英文，可切换简体中文。Windows BAT 建议先运行 `chcp 65001`。
- `--color` / `--no-color`：强制开关 ANSI。交互式终端默认着色；重定向默认无色；环境中有 `NO_COLOR` 时始终无色。交互式下载原地刷新进度，日志只记录最终字节数。缓存和本地包不显示下载条。
- `--server-jar <路径>`：指定用来读取平台元数据的服务端 JAR（相对路径以服务端根目录为基准）。省略时检查根目录的 Paper 系 JAR；无法确认平台或多版本冲突时只显示运行 Loader 的 Java 版本。程序不会启动服务器，加载与否仍看服务端启动日志。
- `--hook <文件>`：可选，按本机规则选择已审核的定制包。无此选项时只认官方插件。
- 退出 0：已就绪，或更新源不可用时保留可识别的现有同通道包。非 0：首次安装失败、通道冲突、重复安装或检查失败等，需要管理员确认。启动脚本应检查退出码。

默认读取官方 releases/latest 指向的稳定版标签，下载同版 SHA256SUMS 和 ModernKnockBack-x.y.z-SHAPSHOT.jar。摘要与文件来自同一个发布者，不能替代独立签名。只接受 x.y.z，保持旧文件名，读取 plugin.yml 判定版本。不会自动降级。仅支持默认 plugins、plugins/update 目录；有待安装 KB 时拒绝更新。更新前备份旧 JAR 到服务端 .modernkb-loader/backup-<原摘要>.jar，再用同卷原子替换。需要回滚时关服、暂停调用 Loader，用备份替换当前 JAR。更新器不负责判断游戏启动是否成功。

## 可选的本地规则

规则是服务端维护者提供的 UTF-8 Properties 文件，不随插件发布。仅使用 Bukkit plugin.yml，不加载第三方类或上传本机插件列表。示例：

```properties
watch.name=ExampleVote
watch.main=example.vote.Plugin
watch.version=1.0.0
display.name=Example · Local
plugin.name=ModernKnockBack
flavor=example
requires=example.api.MatchService
feed=./approved
```

`display.name` 可选，仅作为本地通道的显示名称，默认使用 `flavor`。存在匹配的插件时，读取规则文件相对目录 approved 下的 approved.properties，内容两行：`version=3.8.0-example.1` 和 `sha256=<64位十六进制摘要>`。同目录放 ModernKnockBack-3.8.0-example.1.jar。先放已经独立测试的 JAR，再原子发布清单。该目录是信任边界，插件不能自己指定下载地址。版本后缀、插件名、主类和 requires 对应的类条目必须匹配；类存在并不保证 API 语义兼容。

插件模式可将规则保存为 `plugins/ModernKnockBackLoader/hook.properties`，显式指定规则后，依赖缺失会中止加载。命令行模式使用 `--hook`，没有匹配的依赖时选择官方通道。依赖版本异常或有重复时停止；本地已有跨通道的 KB 也会拒绝覆盖。已有官方 KB 不会被静默换成定制版，首次切换应由管理员明确完成。本工具不合并源码、不构建定制包，不提供运行时战斗逻辑。
