# ModernKnockBack 4.5.0-SHOPSHOT

[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](LICENSE)

Minecraft 1.21.11（Java 21）及 26.1–26.4（Java 25） [下载最新正式版](https://github.com/ImMengXin0/ModernKnockBack/releases/latest)

本仓库的自有代码和文档采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)。已发布的 [4.3.0](https://github.com/ImMengXin0/ModernKnockBack/blob/v4.3.0/LICENSE) 及更早版本、预编译的 Loader 1.1.0 仍按各自发布时的许可使用。第三方组件见 [NOTICE](NOTICE.md#licensing-scope)。

**从 3.9.0 升级：** Classic 默认启用旧版药水时长、力量与虚弱伤害、金苹果效果。若要沿用 3.9.0 的原版效果，请在 `classic/combat.yml` 中将 `legacy-potion-effects`、`legacy-potion-damage` 和 `legacy-golden-apples` 设为 `false`。旧版自然回血及下方的伤害、格挡和物品交互开关默认关闭。Modern 模式不受这些规则影响。

## 安装

### AutoLoader 自动更新（兼容包）

[下载 AutoLoader 1.1.0](https://raw.githubusercontent.com/ImMengXin0/ModernKnockBack/refs/heads/feature/plugins-autoloader/tools/loader/dist/ModernKnockBack-Loader.jar) · [使用说明](tools/loader/README.md) · [校验文件](tools/loader/dist/SHA256SUMS.txt)

把 `ModernKnockBack-Loader.jar` 放进 `plugins/`，正常开服。首次启动自动下载并启用 ModernKnockBack，之后每次开服检查稳定版，无需另下本体或修改启动脚本。

从手动安装切换时，停服后先移出独立的本体 JAR，保留配置目录。如果其他插件硬依赖 ModernKnockBack，请使用下方的手动安装或[启动前命令行模式](tools/loader/README.md#启动前命令行模式)。

### 手动安装

停服后用 `ModernKnockBack-4.5.0-SHOPSHOT.jar` 替换旧版，在 `plugins/` 中只保留一份本体，不与 Loader 同时安装。重启后执行 `/version ModernKnockBack` 核对版本。Loader 1.1.0 只识别旧名称和纯数字版本，因此单独使用 `mvn -Ploader package` 构建的兼容包。

## 命令

`/modernkb`、`/mkb`、`/kb` 是同一组命令别名；`/kbtest` 用于切换模式、重载或检测 KB。所有命令要求 `modernkb.admin` 权限，默认授予 OP。

| 命令 | 作用 |
|---|---|
| `/mkb help` | 查看中文命令帮助。 |
| `/kb gui` | 打开当前模式的配置菜单；仅玩家可用。菜单可选择默认值或 profile，修改后立即校验、保存并应用。 |
| `/mkb` 或 `/mkb status` | 查看插件、服务器、当前模式、profile 数量、击退处理统计、KnockbackSync 状态，以及 Classic 受击间隔、命中距离限制、互推和扩展规则接管状态。 |
| `/mkb list` | 列出当前模式可用的 profile。 |
| `/mkb view <profile>` | 查看指定 profile 当前加载的参数。 |
| `/mkb reload` | 校验并重载当前模式的配置；Classic 同时重载 `item.yml` 和所需的 Modern 配置。 |
| `/kbtest classic` | 切换到 Classic 模式。模式会保存并在服务器重启后继续使用。 |
| `/kbtest modern` | 切换到 Modern 模式。模式会保存并在服务器重启后继续使用。 |
| `/kbtest reload` | 重载当前模式的配置。 |
| `/kbtest profiler open` | 开始记录当前模式的 KB、速度事件、本人速度包、Modern 玩家直接近战的受伤反馈与速度包提交间隔、受击后 1～6 tick 的逐 tick 位移、双方协议号与 Ping，并保存参数与插件环境快照。Classic 的 Modern 物品例外单独标识；切换模式、reload 和 GUI 改参会追加参数快照。 |
| `/kbtest profiler stop` | 停止并在后台生成 `profiler/kb-<会话ID>.html`，返回服务器本机文件链接。报告支持按客户端协议筛选，查看首拍位移、连续有效近战间隔、速度事件和本地发包时序，下载后可离线查看。 |
| `/kbtest profiler status` | 查看采集状态和已记录事件数量。 |
| `/kbtest profiler report` | 再次显示本次插件运行期间最近生成的报告位置和可复制文件链接。 |
| `/mkb get <玩家名或UUID>` | 查看玩家当前 profile 和是否被排除。玩家名仅能解析在线玩家；离线玩家请用 UUID。 |
| `/mkb setprofile <玩家名或UUID> <profile>` | 为玩家指定 profile。使用 `default` 恢复按击打类型自动选择。 |
| `/mkb exclude <玩家名或UUID> <true/false>` | 设置是否排除此玩家；排除只停止本插件修改，不会取消原版击退。 |

## 配置结构

手动安装包的配置目录为 `plugins/ModernKnockBack/`。首次升级时，如果该目录不存在或为空，插件会将旧目录 `plugins/ModernKnockBack-SHAPSHOT/` 整体迁入，保留两套模式配置、玩家设置与历史报告。若两个目录都有内容，优先读取当前目录，不合并或覆盖旧目录。Loader 兼容包沿用旧目录。

| 文件 | 用途 |
|---|---|
| `classic/config.yml`、`modern/config.yml` | 当前模式的总开关、击打分类路由、Bot 识别和 KnockbackSync 策略。 |
| `classic/profiles.yml`、`modern/profiles.yml` | 击退参数。`defaults` 提供继承值；`profiles.<名称>` 只需写出要覆盖的字段。 |
| `classic/combat.yml` | Classic 攻击间隔、疾跑、jump reset、CPS 密度、战斗反馈、药水、金苹果及可选的 `damage`、`defence`、`utilities` 规则。 |
| `classic/item.yml` | Classic 模式下使用高版本原生攻击机制的主手物品列表。 |
| `profiler/*.html` | `/kbtest profiler stop` 生成的离线 KB 报告；每次检测独立保存，不覆盖旧报告。 |

选 profile 的优先级：精确 `matchups` → 玩家手动分配的非 `default` profile（`respect-player-profile: true` 时）→ 类型路由 → `default`。`profiles.yml` 中未写出的字段继承 `defaults`。profile 自己的 `enabled: false` 只关闭该 profile；`config.yml` 的 `enabled: false` 关闭整套模式配置。

Profiler 无需新增配置项，最多记录 15 分钟或 10000 条 KB 事件，达到限制会自动停止并导出；插件正常卸载也会保存进行中的检测。未开启时只检查采集状态。报告中分开显示击退增量、Bukkit 速度事件、受击者连接上的实体速度包（含组合包）和逐 tick 累计位移。包明细最多保留每条事件前 8 个候选，区分本地写出成功、失败、尚未确认；本机编码前的观察不能证明客户端收包或丢包。逐 tick 位移以实际实体 tick 为准，传送、重生、新受击或停止检测会保留已有点、标出中断或缺失。报告按完整六点轨迹统计“前两 tick 未动、之后移动”和“六 tick 均未动”，可按事件编号查看详情。速度事件只在前三 tick 内关联；速度包按同一玩家最近一次未取消击退的轨迹窗口关联，一刀可能有多个击退分量，也可能观察到无关的同玩家速度包。

Classic 报告会记录 `combat.yml` 的全部参数，包括 `damage`、`defence` 和 `utilities`。若检测到 OldCombatMechanics，报告会标记本插件跳过的扩展规则；Modern 模式和 Classic 的 Modern 物品例外不读取这份文件。近战间隔按同一受击者实际生效的普通 Classic 近战击退计算，传送、重生、配置变化或其他有效击退会中断统计。双方协议号优先取自 ViaVersion，否则使用 Paper 可见的协议号；经过代理转换时，服务器看到的协议号不一定等于客户端原始版本。

报告的 Ping 是服务器提供的往返延迟估计，事件处理耗时和 KB 到速度事件的时间仅代表服务端阶段；无法据此测量客户端收包时间或真实丢包率。插件列表、监听顺序和向量改写只帮助排查相关性，不自动认定某个插件造成了改写。HTML 不上传数据、不依赖外部网站；文件链接指向服务器磁盘，远程管理员应下载 HTML 后打开。报告会包含参测玩家名称与 UUID，应按管理数据保管。

## 两种模式共用的 `config.yml`

| 参数 | 含义 |
|---|---|
| `config-version` | 配置格式版本，当前为 `1`，不要手动修改。 |
| `enabled` | 当前模式的总开关。关闭后不修改 KB。 |
| `affect-other-living-entities` | 是否修改普通生物 KB。`false` 时玩家和已识别 Bot 仍可处理。 |
| `respect-player-profile` | 是否优先采用玩家手动分配的非 `default` profile。精确 `matchups` 仍优先。 |
| `bot-metadata` | Bukkit metadata 名称列表。实体匹配任一名称时识别为 Bot；API 的 Bot 标记可覆盖此判断。 |
| `compatibility.knockbacksync` | `preserve-y` 或 `before-sync`。Modern 默认 `preserve-y`：真实玩家近战的 Y 分量留给 KnockbackSync；`before-sync` 允许先写入完整向量，但后续同步仍可能改写 Y。KBS Bukkit `1.3.6-dev-b142` / `b143` 全局或受击者个人同步关闭时，Modern 按本服 Y 参数计算；重新开启即时生效。其他版本按插件启用状态兼容。Classic 默认 `before-sync`，并由 `combat.yml` 的速度保护控制最终速度事件。 |
| `profiles` | 击打类型到 `profiles.yml` profile 名称的映射。默认包括 `melee`、`bot-melee`、`arrow`、`crossbow`、`trident`、`mace`、`spear`、`sweep`、`shield-block`、`fishing-rod`、`wind-charge`、`explosion`、`crystal`、`tnt`、`regularity`、`grim-reaper`、`other-projectile`、`damage`、`unknown`。 |
| `matchups` | 可选的精确覆盖，格式为 `<击打类型>.<攻击者类别>.<受击者类别>: <profile>`。类别是 `player`、`bot`、`other`、`unknown`；例如 `arrow.player.bot: arrow_to_bot`。目标 profile 必须已定义。 |

普通近战中只要攻击者或受击者是 Bot，就走 `bot-melee` 路由。自定义 profile 可在 `profiles.yml` 的 `profiles:` 下新增，再从路由或 `matchups` 指向它。

## Classic 参数

### `classic/profiles.yml`

Classic 参数是目标速度值，不是格数。普通默认值：水平 `0.4`、地面 Y `0.36075`、空中 Y `0.24775`、疾跑水平附加 `0.5`、附加 Y `0.1`。可选的高级字段不一定出现在新配置模板中，但可添加到 `defaults` 或单个 profile。

玩家从灵魂沙或蜂蜜块受击离地时，如果第一步仍会受到方块减速，Classic 会短暂提高移动效率，3 tick 后移除。灵魂疾行已完全抵消减速或第一步已离开减速范围时不叠加。此处理无需配置，不改变冰面滑度、黏液块弹跳和正常行走时的方块减速。

| 参数 | 含义 |
|---|---|
| `enabled` | 当前 profile 是否参与修改 KB。 |
| `classic.horizontal` | 地面和空中共用的水平基础速度简写；`horizontal-ground`、`horizontal-air` 可分别覆盖。 |
| `classic.horizontal-ground` / `classic.horizontal-air` | 地面／空中的基础水平速度，不含疾跑和击退附魔加成。 |
| `classic.vertical-ground` / `classic.vertical-air` | 地面／空中的基础 Y 速度。 |
| `classic.horizontal-retention` | 受击前水平动量保留比例。`0` 不保留，`0.5` 保留一半。 |
| `classic.vertical-retention` | 受击前垂直动量保留比例。普通受击和 jump reset 都使用此值；设为 `0` 时不会把起跳速度叠加到本次上推。 |
| `classic.sprint-horizontal` | 疾跑近战的额外水平速度。 |
| `classic.sprint-vertical` | 有疾跑或击退附魔带来的水平加成时，额外增加一次 Y 速度。 |
| `classic.enchantment-horizontal` | 击退附魔每级增加的水平速度，默认每级 `0.5`。 |
| `classic.vertical-max` | 最终向上 Y 速度上限。 |
| `classic.respect-resistance` | 是否应用其他抗击退属性。Classic 始终忽略下界合金护甲自带的抗击退；开启时仍保留其他抗性影响。 |
| `classic.y-limit-enabled` | 是否启用近战高度限制，默认关闭。 |
| `classic.max-height` | 超过离地高度阈值后触发 Y 限制，单位为方块。 |
| `classic.vertical-after-limit` | 触发高度限制后使用的 Y 速度。 |

Classic 中，玩家用弓射出的普通箭和手抛的鸡蛋、雪球都从旧版右手侧偏移 0.16 格、眼下 0.10 格处发出，使用 1.8.9 高斯散布，不继承跑动、跳跃或下落速度。

普通箭按原生蓄力系数乘以 `3.0` 计算初速，拉满 20 tick 时为 3 格/tick。每次松弦只调整第一支普通箭，后续飞行、附魔和命中由核心处理。弩、药箭、光灵箭、技能补射及 Modern 模式保留原有弹道。将 `BOW` 加入 `classic/item.yml` 的 `modern-items` 也可保留原有弓箭弹道。

鸡蛋和雪球的基础初速为 1.5 格/tick。飞行先移动，再按空气 `0.99` 或水 `0.8` 保留速度，并扣减 `0.03` 垂直速度。发射器沿用核心弹道。

Classic 中玩家投出的鸡蛋和雪球命中其他玩家时共用 `classic/config.yml` 的 `egg-snowball` 路由。默认调 `classic/profiles.yml` → `profiles.egg_snowball.classic`：`horizontal: 0.40` 是沿入射方向的水平速度，`vertical-ground: 0.34`、`vertical-air: 0.28` 分别为接地和空中的上抬速度（格/tick）。零伤害命中共用鱼竿的受击和接刀保护窗口；不会改变孵鸡或雪球打烈焰人的规则。修改后用 `/kbtest reload` 生效。

鱼竿使用独立 profile。`profiles.fishing_rod.classic` 默认水平 `0.50`、地面和空中 Y `0.34`，不加近战疾跑推力。Classic 零伤害竿命中玩家时，先确认受击和速度事件，再在同一 tick 发送受伤反馈、固定方向动画和一次速度。命中不扣血、收杆不拉人；同一鱼钩不能重复击退。受击者由客户端播放受伤声；出杆者和旁观者在 16 格内且能看到目标时也会听到一次受伤声。无需额外配置。

命中后浮漂立即挂到目标身高的 80% 处，受击者本人看不到贴脸的钩子。快速右键收杆时，已经飞行过的鱼钩会在收回前检查当前这一步，不补算后续弹道。高 CPS 连杆碰到仍在受击保护期的玩家时，鱼钩沿原弹道继续飞，不能再挂人或追加击退，也不会刷新保护期。

从鱼竿切到剑时，先判定当前一步，再立即清掉旧钩；另一只手仍持竿时不清掉。切回鱼竿仍遵守出杆间隔。默认两次鱼竿击退至少间隔 10 tick，本人零伤害竿接普通剑最早在第 9 tick 同时结算近战伤害和击退，提前的点击不会排队。

开启 `rod-tuning.legacy-flight` 时，鱼钩从手侧 0.16 格、眼下 0.10 格抛出，使用旧版散布，不叠加玩家移动速度。空中每 tick 先移动，再从垂直速度减去 `0.04 × gravity-multiplier`，最后各方向乘 `0.92`。挂人、落地或入水后结束飞行修正。

升级只补缺失字段。要按旧版基准试打，请将 `classic/profiles.yml` → `profiles.fishing_rod.rod` 下的水平速度、垂直速度和重力倍率都设为 `1.0`。旧配置中的水平 `1.15` 会继续生效：忽略散布时，平抛约为 `1.5 × 1.15 = 1.725` 格/tick。手动分配其他 profile 时，检查该 profile 及 `defaults.rod`。修改后用 `/mkb reload` 载入，`/mkb status` 查看实际保护窗口。

### `classic/combat.yml`

tick 按服务器 tick 计；20 TPS 时 10 tick 约为 500 毫秒。这里的间隔是受击保护，不是攻击者的点击冷却。

| 参数 | 含义 |
|---|---|
| `hit-interval-ticks` | 同一受击者普通近战的最小受击间隔，默认 `10`。保护期内的攻击不排队执行。 |
| `rod-hit-interval-ticks` | 鱼竿重复受击间隔；实际间隔取此值与 `hit-interval-ticks` 的较大值。 |
| `rod-melee-interval-ticks` | 通用接刀保护，取三个间隔字段的最大值。鸡蛋、雪球、他人攻击和非普通剑都保留完整窗口。 |
| `rod-tuning.legacy-flight` | 默认 `true`，使用 1.8.9 的出手点、初速、散布及空中弹道；`false` 沿用原先核心弹道。两者都叠加 profile 的倍率。 |
| `rod-tuning.rewind-ticks` | `0` 关闭，默认 `1`。仅直接检测未命中时，按目标近期横移复查本步轨迹，最多补偿 0.5 格横移，不增加前向距离。设 `2` 时，出杆者 ping 超过 50 ms 且历史连续才多回看一拍。 |
| `rod-tuning.sword-advance-ticks` | `0` 关闭，默认 `1`，最大 `2`。仅本人零伤害竿接 Classic 普通剑可提前，默认 10 → 9 tick；连杆仍为 10 tick。提前后最早为第 8 tick；原窗口 ≤8、鱼竿保护长于近战或有额外免疫时不提前。第一刀被金心或抗性完全减伤时，仍处理服务器实际产生的击退。被拦截的点击不排队。 |
| `disable-sweep` | `true` 时关闭横扫攻击。 |
| `legacy-hit-effects` | `true` 时隐藏部分现代攻击提示粒子和提示音，保留受击变红、受伤声及暴击／附魔反馈；不改变伤害和 KB。 |
| `protect-velocity-from-sync` | 是否在速度事件中保护本次 Classic 速度，降低同步插件覆盖该速度的可能。 |
| `stop_sprint` | `false` 时按客户端疾跑状态计算 KB，攻击后的服务器疾跑重置不会消耗下一刀的疾跑加成；玩家主动停止疾跑仍生效。`true` 时按服务器疾跑状态计算。 |
| `jump-reset-enabled` | 是否识别并应用 jump reset 的水平动量保留。反向动量最多抵消本次水平推力的 75%，保留至少 25% 前向推力。 |
| `jump-reset-window-ticks` | 确认跳跃输入、跳跃事件及成功移动的有效窗口长度，默认 `2` tick。 |
| `click-density-enabled` | 同时采样瞬时双击与最近 10 tick 的持续对点，取较强的一项，最多减少自身沿受击方向的水平退速 20%。20 TPS 下，稳定 13 CPS 约减 4–6%，20 CPS 减 12%。停手 4 tick 清零。 |
| `legacy-axe-damage` | 是否在 Classic 中把标准木／金、石、铁、钻石斧基础总伤害适配为 1.8 数值 4/5/6/7。它改变伤害，不是 KB 参数。 |
| `legacy-potion-effects` | 默认开启。按旧版时长处理标准饮用和喷溅药水，例如延长再生饮用 120 秒、喷溅最多 90 秒。喷溅保留距离衰减；瞬间、滞留、带自定义效果或时长倍率的药水不改。 |
| `legacy-potion-damage` | 默认开启。力量每级 +130%，虚弱每级 -0.5 点，替代对应原版攻击属性加成。主手是 `modern-items` 时使用原版加成。 |
| `legacy-golden-apples` | 默认开启。普通金苹果提供再生 II 5 秒，附魔金苹果提供再生 V 30 秒、抗性提升 I 与抗火 I 各 5 分钟。两者均提供伤害吸收 I 2 分钟。已有自定义食用组件的苹果、合成配方和食用冷却不改。 |
| `legacy-natural-regen` | 默认关闭。开启后，原版自然回血每 80 tick 回复半颗心，增加 3 点消耗度。保留自然回血游戏规则，不改变药水再生或插件治疗。 |

以上四项只作用于 Classic 中未被排除的玩家。加载时若检测到 OldCombatMechanics，由它管理这四项，避免叠加。修改后执行 `/mkb reload`；已获得的药水效果不会被清除或重新计时。

旧字段 `reset-sprint-on-hit` 仅作兼容：未设置 `stop_sprint` 时可代替它；不要同时设置相反的值。

#### Classic 可选规则

下面三组开关默认关闭，只对 Classic 中未被排除的玩家生效。启动时检测到 OldCombatMechanics（OCM）会跳过这三组规则，避免同一效果计算两次。

例如，只想让剑能右键格挡、锋利按旧版计算、喷溅药水按旧版出手，可在 `classic/combat.yml` 中修改以下字段。已有同名段时直接改值，不要重复添加段名。保存后在 Classic 模式执行 `/mkb reload`。

```yaml
damage:
  sharpness: true
defence:
  sword-blocking: true
utilities:
  potion-throwing: true
```

完整默认值见 [classic/combat.yml](src/main/resources/classic/combat.yml)。下表参数按所属段填写，例如在 `defence:` 下设置 `pearl-cooldown-ticks`。

##### 伤害与护甲（damage）

| 参数 | 含义 |
|---|---|
| `tools` / `sharpness` | 主手剑和镐 +1、锹 -0.5、三叉戟近战 -1，不覆盖自定义攻击属性。斧头仍用 `legacy-axe-damage`。锋利补足到每级 1.25 点，仅计算玩家实际近战攻击。 |
| `sprint-criticals` | 符合下落暴击条件的疾跑近战补 50% 基础伤害，原生暴击不重复加成。 |
| `armour` / `random-protection` | 玩家受近战、弹射物、爆炸伤害时每点护甲减伤 4%，上限 80%。保护附魔按旧版点数另算；随机开关仅在此减伤规则启用时生效。 |
| `durability` / `wear-per-hit` | 近战与弹射物命中时，每件受损护甲消耗指定耐久（默认 1，范围 1–64），保留耐久附魔已抵扣的部分。 |

##### 格挡与交互距离（defence）

| 参数 | 含义 |
|---|---|
| `sword-blocking` | 右键主手剑举剑减速。可格挡的伤害在护甲计算前降为 `(原伤害 + 1) / 2`，原伤害 ≤ 1 时保持原值。长按仍会正常受击和击退，松开右键后可出刀。 |
| `shield-reduction` | 单独调整盾牌：可格挡的伤害剩余 `(原伤害 - 1) / 2`，最低为 0。保留原生盾牌格挡机制。两个开关均不覆盖自定义格挡组件。 |
| `disable-offhand` | 限制副手交换、交互、食用、射击及副手图腾，不删除原有物品。 |
| `limit-reach` | 默认关闭，沿用 3.9.0 的原生命中判定。开启后只在原生攻击请求上额外检查距离：攻击者眼睛到目标碰撞箱最近点，生存 / 创造上限 `survival-reach` / `creative-reach` 默认 3 / 4 格。`hitbox-margin` 默认 0.1 格，只在计算时对各面放宽，不改变实体大小或补发攻击。攻击双方任一玩家被排除、主手属于 `modern-items` 时均跳过。 |
| `change-pearl-cooldown` | 启用后，`pearl-cooldown-ticks` 替代末影珍珠的使用冷却（0–12000，默认 0）。 |

例如，正对目标、眼睛与目标身体等高时，若身体前沿距离为 3.05 格，`3.0` 上限配 `0.1` 余量不会拦截已有攻击请求，配 `0.0` 则会拦截。两种配置都不能让原本挥空的攻击命中。要保持 3.9.0 的手感，保留 `limit-reach: false`。玩家间防互推与鱼钩的 0.3 格碰撞余量由各自的逻辑处理，和这项余量不相加。

##### 投掷与物品交互（utilities）

| 参数 | 含义 |
|---|---|
| `potion-throwing` / `instant-fire` | 还原喷溅药水出手位置和初速度，不改变滞留药水。接触火焰或灵魂火时立即点燃，`fire-ticks` 默认 120。 |
| `free-brewing` | 打开空燃料酿造台时临时补 1 点燃料，最后一位玩家关闭时收回未使用的临时燃料。 |
| `restrict-crafting` | 按 `denied-recipes` 列出的产物限制玩家合成（默认 `[SHIELD]`），不注销服务器配方。 |
| `disable-chorus-fruit` / `limit-chorus-teleport` / `change-chorus-food` | 禁食优先；也可只修改原版紫颂果传送的抽样半径 `chorus-distance`（1–8）或营养值和饱和度 `chorus-nutrition` / `chorus-saturation`（默认 4 / 2.4）。 |

### `classic/item.yml`

| 参数 | 含义 |
|---|---|
| `modern-items` | 列表内的主手物品使用原生攻击冷却，直接近战命中从 Modern 配置读取 KB。添加 `BOW` 还会保留原有弓箭弹道，箭矢命中仍走远程击退路由。默认是七种长矛和 `MACE`。设置为 `[]` 可关闭全部例外。 |

## Modern 参数

### `modern/profiles.yml`

Modern 普通模式调整原生 KB 增量：最终速度由原有速度和击退增量组成。倍率 `1.0` 保持原值；这些倍率不是击退距离。

1.21.11～26.3 核心：箭、弩箭、三叉戟和鱼钩碰撞若在首次同步前恰好多算一步普通阻力与重力，自动恢复该次命中的目标速度。26.4 沿用核心同步。判断依据是服务器物理，不按客户端版本或 Ping 加力。详见[原生公式与发送校验](docs/NATIVE-KB.md)。

| 参数 | 含义 |
|---|---|
| `enabled` | 当前 profile 是否参与修改 KB。 |
| `horizontal.ground` / `horizontal.air` | 地面／空中水平击退增量倍率。 |
| `vertical.ground` / `vertical.air` | 地面／空中垂直击退增量倍率。 |
| `modern.sprint-multiplier` | 疾跑近战的额外倍率。 |
| `modern.critical-multiplier` | 暴击近战的额外倍率，不改变暴击伤害。 |
| `modern.weak-hit-multiplier` | 未满蓄力近战倍率：蓄力 0 时使用该值，满蓄力时过渡到 `1.0`。 |
| `limits.horizontal` | 水平击退增量长度上限；`0` 不限。 |
| `limits.upward` | 向上击退增量上限；`0` 不限。 |
| `limits.downward` | 向下击退增量绝对值上限；`0` 不限。 |

疾跑、暴击和蓄力倍率用于近战／横扫。原生攻击冷却、伤害及武器机制仍由服务器处理。

### Modern 原生公式参数

| 参数 | 含义 |
|---|---|
| `native.enabled` | 尝试按已验证的原生攻击公式调整击退。公式或事件数据不匹配时自动回退到普通倍率路径。 |
| `native.horizontal-retention-ground` / `native.horizontal-retention-air` | 地面／空中时受击前水平动量的保留比例；原版公式常用 `0.5`。 |
| `native.vertical-retention-ground` | 地面命中时受击前 Y 速度的保留比例。 |
| `native.vertical-max-ground` | 原生公式下地面击退后的 Y 速度上限。 |
| `native.air-vertical-mode` | `preserve` 保留原生空中 Y；`add` 根据上限添加向上的 Y 速度。 |
| `native.vertical-max-air` | `air-vertical-mode: add` 时使用的空中 Y 速度上限；不会为满足上限而降低更快的上升速度。 |

### 两种模式共用的鱼竿 profile 参数

在 `profiles.yml` 的 `defaults.rod` 设置全局继承值，也可在 `profiles.<名称>.rod` 单独覆盖。

启用鱼竿控制时，Classic 和 Modern 都会在 1.21.11、26.1.x、26.2 核心上，为 26.3、26.4 玩家补发主手和副手的出杆、收杆动画。仅发送给正在追踪该玩家的其他客户端，无需额外配置。插件优先通过 ViaVersion 识别出杆者的协议；若代理已转换协议且后端看不到原版本，则不补发。

| 参数 | 含义 |
|---|---|
| `rod.enabled` | 是否启用插件鱼竿控制；Classic 下也控制自定义鱼竿 KB。 |
| `rod.cast-interval-ticks` | 两次成功出杆的最短间隔。 |
| `rod.recast-delay-ticks` | 收杆后再次出杆前的最短等待时间。 |
| `rod.horizontal-speed-multiplier` | 水平初速倍率，`1.0` 保留所选弹道的初速。 |
| `rod.vertical-speed-multiplier` | 垂直初速倍率，`1.0` 保留所选弹道的初速。 |
| `rod.gravity-multiplier` | 重力倍率；`1.0` 保留所选弹道的重力，调高会更快下落。 |
| `rod.max-distance` | 鱼钩飞行距离上限；`0` 不添加距离限制。 |
| `rod.max-lifetime-ticks` | 鱼钩寿命上限；`0` 不添加寿命限制。 |
| `rod.impact-strength` | 鱼钩碰撞 KB 强度；`0` 关闭碰撞 KB。Classic 中 `0.4` 是完整向量强度；Modern 中作为原生击退强度使用。它不增加鱼竿伤害，也不控制收杆拉回力度。 |
