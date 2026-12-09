# Minecraft 26 系列：击退适配与验证

同一个插件 JAR 保留 `api-version: 1.21.11`。1.21.11 可以继续使用 Java 21，26 系列核心用 Java 25。无需新增配置，也不按客户端版本、协议号或 ping 调整力度。

| 版本 | 与战斗相关的变化 | 插件处理 |
| --- | --- | --- |
| [26.1（Tiny Takeover）](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-1) | 长矛使目标下坐骑的速度阈值有调整。 | `classic/item.yml` 中走 Modern 的武器仍由核心判定；没有给长矛叠加 Classic 推力。26.1 客户端与 26.1.1、26.1.2 同属协议 775；Paper 核心实际验证的是后两个补丁版。 |
| [26.2（Chaos Cubed）](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-2) | 击退抗性的下限从 0 降到 −2；新增地面摩擦、空气阻力和弹性相关属性。 | Modern 保留服务端已计入抗性的强度。Classic 维持原有 0～1 抗性规则；床、黏液块、药水、数据包等造成的后续移动仍按实际环境处理。 |
| [26.3（Wilderness Bound）](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3) | 新增指定无敌时长的实体数据；修复嘎枝受击退影响的问题。 | Classic 继续通过 Bukkit 读取伤害冷却，不把无敌状态当作一次命中。适配了服务器速度同步标志及速度包访问方法的变更。 |
| [26.4（Deep Freeze）](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4) | 雪球现在能零伤害击退玩家；新增原生冰球和物品标签 `minecraft:knocks_back_players_even_with_zero_damage`。MC-297196 修复击退同步延迟不一致，MC-164558 修复被玩家骑乘的生物偶尔缺失垂直击退。 | Classic 玩家投掷的雪球、鸡蛋共用 `egg_snowball`。核心已对该次命中产生击退时，修改原事件；取消的事件不会在弹体消失时补发。Modern 使用原生判断及 `projectile` 参数，冰球保持自己的伤害。 |

## 实际测到了什么

2026-12-09 在隔离的回环服务器上以两个无界面的原生协议客户端连接，分别启动 Paper 1.21.11 #132、26.1.1 #29、26.1.2 #74、26.2 #135、26.3 #273、26.4 #53。26.4 测的是 Paper 的 Alpha 构建。每次将两名玩家复位到同一块平地，使用插件默认配置；同时记录服务端 KB 事件和受击方**自己的**速度包。下表是沿 +X 命中、Z 为 0 的结果；Y 代表速度，不是飞行高度。

| Classic 场景 | 水平速度 | Y 速度 | 受击方速度包 |
| --- | ---: | ---: | ---: |
| 普通铁剑 | 0.4 | 0.36075 | 1 |
| 鱼竿 | 0.5 | 0.34 | 1 |
| 雪球或鸡蛋 | 0.4 | 0.34 | 各 1 |
| 同 tick 两枚雪球，3 tick 后接近战 | 0.4 | 0.34 | 合计 1 |
| 普通箭 | 0.4 | 0.36075 | 1 |
| 投出的三叉戟（保留原有原生计算分支） | 约 0.4 | 约 0.36080 | 1 |

旧核心上的箭曾算出 `(0.4, 0.36075, 0)`，发包时却只剩 `(0.21840, 0.27514, 0)`：原生 tracker 派发前已经结算了一步摩擦与重力。现在只在同一有效投射物命中对应的首个速度事件中，三个分量都符合这一步衰减时，才使用命中时的目标速度。不会新增速度包，也不把墙体碰撞、主动改速或几 tick 前的旧击退覆盖回来。Modern 不使用此修正。

26.4 的 Modern 雪球和冰球均触发一次原生投射物击退；默认鸡蛋没有被强制添加 Modern KB。26.4 普通地面近战、目标抗性为 −2 时，Modern 实测水平速度约 `1.2`，Classic 仍为 `0.4`。没有为新版重复乘抗性。

另以 ViaVersion 5.12.3 在**同一台 1.21.11 测试服**分别用 26.1 系列攻击端对 26.3 受击端、1.21.11 攻击端对 26.2 受击端进行测试。所测 Classic 场景的受击方速度载荷与原生服务器样本一致。26.4 验证的是原生连接，未验证通过协议转换连接 26.4。没有在 26 系列的每个 Leaf、ASPaper、Folia 或第三方同步插件组合上实测。以上测量不等价于真实客户端的画面、网络抖动或不同地形下的位移完全一致。

[逐版本测试记录](verification/minecraft-26.json)包括受击方的速度载荷十六进制（不含实体 ID 和包头）。要复查启动时的核心符号、碰撞队伍数据、速度包分组、Classic jump reset 与 Modern 抗性样例，可用 `tools/verify-cross-version.ps1`，传入 `-JdkHome`（JDK 25）、`-PluginJar` 和一个或多个 `-RuntimeDirectory`（各自包含 Paperclip 已展开的 `versions/` 与 `libraries/`）。此脚本不启动服务器。
