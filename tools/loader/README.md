# ModernKnockBack Loader

可选的 Java 21 启动前更新器，独立构建。它不在 Bukkit 中运行，不接触已运行的服务端，也不执行下载包里的代码。只在服务端已关闭、准备启动时调用，不要把 Loader 放进 plugins。

## 构建和使用

在 tools/loader 下运行 `mvn package`，将 `target/ModernKnockBack-Loader.jar` 放在服务端根目录或公共工具目录。先创建服务端的 plugins 目录。请先在测试服验证，勿对运行中的服务端执行安装。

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

没有匹配的依赖时选择官方通道。依赖版本异常或有重复时停止；本地已有跨通道的 KB 也会拒绝覆盖。已有官方 KB 不会被静默换成定制版，首次切换应由管理员明确完成。本工具不合并源码、不构建定制包，不提供运行时战斗逻辑。
