# Modern 原生击退参数：推力与旧速度保留

modern 原生模式依据 LivingEntity 受击公式，将新增推力与旧速度保留分开计算，适用于 Minecraft 1.21.11 / Java 21+。modern 不重写攻击冷却。AIR_DRAG_MODIFIER、FRICTION_MODIFIER、BOUNCINESS 未在本地 1.21.11 Bukkit API 中公开，不直接引入这些字段。classic 的攻击节奏及速度保护见 [模式说明](COMBAT-MODES.md)。

## 解决的问题

1.0 对整个原生增量乘 H。普通原生水平公式为 `Vnew = 0.5 * Vold + Push`，所以旧做法变成 `Vnew = (1 - H/2) * Vold + H * Push`。降低 H 同时增加旧速度的保留，未必缩短每种运动状态下的位移。

1.1 可选原生模式先从事件恢复 `Push = Delta + 0.5 * Vold`，然后分别计算：

```text
Vnew.xz = retention * Vold.xz + horizontalMultiplier * extraMultiplier * Push.xz

地面：
Vnew.y = min(vertical-max-ground,
             vertical-retention-ground * Vold.y + K * vertical.ground * extraMultiplier)

空中 preserve：保持事件原有 Y 增量（匹配原生公式时约为 0）
空中 add：增加 max(0, min(K * vertical.air * extraMultiplier, vertical-max-air - Vold.y))

最后仍向 Paper 写回 Delta = Vnew - Vold，不调用玩家 setVelocity。
```

K 来自 Paper 提供的抗性处理后强度，不再次乘抗击退属性。推力方向从向量恢复，不读攻击者位置，不在 Folia 上跨区读取攻击者。空中 add 只补充正向抬升，不会为了满足上限强制压低已经超过上限的上升速度。

例如：受击前沿推力方向速度 1.0，原生推力 0.4，H=0.9，retention=0.5。旧模式得到 0.91；新模式得到 `0.5 + 0.36 = 0.86`。

## 配置

在 profiles.yml 的具名 profile 下启用；以下使用原版保留比例和地面 Y 上限，仅降低新增水平推力：

```yaml
profiles:
  player:
    native:
      enabled: true
      horizontal-retention-ground: 0.5
      horizontal-retention-air: 0.5
      vertical-retention-ground: 0.5
      vertical-max-ground: 0.4
      air-vertical-mode: preserve
      vertical-max-air: 0.4
    horizontal:
      ground: 0.95
      air: 0.90
    vertical:
      ground: 1.0
      air: 1.0
```

| 新字段 | 范围 / 默认值 | 含义 |
| --- | --- | --- |
| native.enabled | false | 启用普通受击原生公式模式 |
| native.horizontal-retention-ground | 0～1 / 0.5 | 地面旧水平速度保留比例 |
| native.horizontal-retention-air | 0～1 / 0.5 | 空中旧水平速度保留比例 |
| native.vertical-retention-ground | 0～1 / 0.5 | 地面旧 Y 速度保留比例 |
| native.vertical-max-ground | 0～4 / 0.4 | 地面公式计算后 Y 的上限；0 就是上限为0，不代表不限 |
| native.air-vertical-mode | preserve / add；默认 preserve | 原生空中保留，或额外补充抬升 |
| native.vertical-max-air | 0～4 / 0.4 | add 模式允许补充到的 Y 上限；不会降低已有更快上升 |

原 horizontal/vertical 和 modern 字段在 native 成功时作用于新增推力，不再乘旧速度保留项。modern 的疾跑/暴击/弱击倍率仍由已有快照判定。`vertical.air` 在 preserve 模式下不创造新的空中 Y。

`limits.horizontal/upward/downward` 的旧含义保持不变：它们在计算后限制增量，0 不限。这与 native.vertical-max-ground 的最终速度上限不同。增量限幅可能削弱公式需要的减速量；要严格观察原生公式，保持 limits 全部为0。扩展 API 监听器也可以进一步改变计算结果。

## 事件边界与兼容

- 只对现代 Paper 层级的 `com.destroystokyo.paper.event.entity.EntityKnockbackByEntityEvent` 的普通受击原因尝试恢复公式。这个类属于 Paper 事件继承体系，不是 Bukkit 已废弃的同名事件。
- 排除 EXPLOSION 和 PUSH：爆炸、风弹、箭矢冲击附加推力继续使用增量模式，避免套错公式。一次箭命中可能既有普通受伤组件又有附加 PUSH，各自仅处理一次。
- 本插件显式作用域内的鱼竿碰撞是已知 native knockback 调用，虽然没有实体来源子事件，也可以从向量推导 K 并核对 Y 后使用新模式。其余无强度元数据的普通事件退回增量模式。
- 恢复前检查水平推力长度与事件强度、Y 与地面/空中公式是否一致，容差用于 float 精度。发现其他插件/核心改动、无效值或零强度时退回旧的增量倍率，不强行覆盖成原版公式。该检查不能证明不存在所有外部改动，只能排除明显不匹配。
- modern 的 KnockbackSync preserve-y 在原生公式与增量计算两条路径中都优先，且扩展事件执行后仍恢复原 Y。需要自定义近战 Y 时要明确使用 before-sync，但最终 Y 仍可能被 KnockbackSync 替换。
- 只在受击者当前拥有区域读取其速度，立即修改事件增量。没有异步玩家速度修改、没有下一 tick 补打。
- 后续空气阻力、地面摩擦、攻击者命中后减速、无敌帧、攻击冷却、鱼竿收杆拉回不属于这次公式扩展，保持服务器原有处理。

## Modern 首次速度同步

无抗击退装备、石头平地、目标静止时，受击前 Y 约为 `-0.0784`。普通箭的新增水平推力是 `0.4 × 0.95 = 0.38`，地面目标 Y 是 `min(0.4, -0.0784 / 2 + 0.4) = 0.3608`。部分核心在首次把远程击退发给玩家前已经执行了一步移动，结果变成：

- 水平：`0.38 × 0.91 × 0.6 = 0.20748`。
- 垂直：`(0.3608 - 0.08) × 0.98 = 0.275184`。

对 1.21.11、26.1.x、26.2、26.3，只有箭、弩箭、三叉戟和本插件实际鱼钩的碰撞进入检查。用命中前速度加最后一个被接受的事件增量还原目标，包含冲击附魔追加的 PUSH。核对区域归属、同一次伤害、配置快照、排除及取消状态、受击者当前 tick 或下一 tick，以及根据脚下方块或空中阻力和实际重力推算的 X/Y/Z。三轴必须同时吻合，且速度事件没有另行改写，才在本次速度事件恢复目标。每个样本最多消费一次；不会创建第二个包。鱼钩碰撞不要求产生伤害，`HitContext.source()` 是鱼钩 UUID，`attacker()` 仍是持竿者。

[26.4 的 MC-297196 修复](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)已调整同步时机，该核心跳过检查。判断依据是服务器版本。跨版本客户端不额外乘系数；水中、熔岩、攀爬、滑翔、飞行、乘坐、关闭重力和与普通单步不符的速度保留核心处理。近战、爆炸、风弹以及收杆拉回不经过这项修正。

`preserve-y` 在 KnockbackSync Bukkit `1.3.6-dev-b142` 和 `1.3.6-dev-b143` 上按全局和受击者个人同步状态判断。两者都开时，玩家近战保留原生 Y 供 KBS 按自己的延迟与落地条件决定是否调整；任一关闭时，恢复 Modern 的 Y 参数。插件启用时预热已开启的 KBS 方块映射。未知构建沿用插件启用状态；个人状态接口不可用时以全局状态为准。`before-sync` 允许 Modern 先修改 Y，后续 KBS 仍可能改写。

### 实服协议对照

隔离服使用两个无渲染协议客户端，对照服务端事件与受击方本人收到的速度载荷。最终包验证了以下 14 组连接，共 132 次命中，各一次本人速度包：

| 核心 | 攻击端 → 受击端 | 命中数 |
| --- | --- | ---: |
| Leaf 1.21.11 #185 + ViaVersion 5.13.0 | 1.21.11 → 1.21.11 / 26.1 / 26.2 / 26.3 / 26.4；26.4 → 1.21.11 | 54 |
| AdvancedSlimePaper 1.21.11 #17060、Folia 1.21.11 #14 | 同版本 | 18 |
| Paper 1.21.11 #132、26.1.1 #29、26.1.2 #74 | 同版本 | 27 |
| Paper 26.2 #135、26.3 #273、26.4 #53 | 同版本，另测抗击退属性 −2 | 33 |

每组覆盖普通近战、疾跑近战、击退 II、普通箭、下界合金胸甲受箭、三叉戟、冲击 II 箭、弩箭、鱼钩碰撞。没有把 26.2 起才有的负抗性强行映射到旧核心。以下为石头平地上，沿 +X 命中的首次速度，取到小数点后五位：

| 场景 | Leaf 原包 X / Y | Leaf 修正后 X / Y | Paper 26.4 X / Y |
| --- | --- | --- | --- |
| 普通近战 | 0.40000 / 0.36080 | 0.40000 / 0.36080 | 0.40000 / 0.36080 |
| 疾跑近战 | 0.70000 / 0.40000 | 0.70000 / 0.40000 | 0.70000 / 0.40000 |
| 普通箭 | 0.20748 / 0.27518 | 0.38000 / 0.36080 | 0.38000 / 0.36080 |
| 下界合金胸甲受箭 | 0.18673 / 0.23598 | 0.34200 / 0.32080 | 0.34200 / 0.32080 |
| 三叉戟 | 0.21840 / 0.27518 | 0.40000 / 0.36080 | 0.40000 / 0.36080 |
| 鱼钩碰撞 | 0.10920 / 0.07918 | 0.20000 / 0.16080 | 0.20000 / 0.16080 |

另在 Leaf 上把测试服 `vertical.ground` 设为 0.5，验证两版 KBS 的个人开关、全局开关及策略切换：无抗性地面近战委托时 Y 为 0.3608，个人或全局同步关闭时为 0.1608。使用 b143 和未安装 KBS 的两组连接分别模拟无额外延迟、双向各 50 ms、双向各 90 ms 并各自加入 ±17 ms 抖动，48 次命中各收到一次本人速度包。另测空中斜向移动：KBS 在延迟条件下可单独修正落地 Y，Modern 不叠加预测。

测试衡量的是传输向量与次数。不同输入、地形、客户端插值、反作弊纠正及真实公网重传仍可能影响最终位移和观感；未测试真实丢包率。

## 升级与诊断

替换旧 Jar，确保服务器 plugins 中仅有一个 ModernKnockBack Jar，正常重启加载。旧 config.yml、profiles.yml、players.yml 无需删除；旧根目录配置迁移到 modern/，缺失的内置项按当前模板补全。显式设置的 native.enabled=false 保留，不自动覆盖已有值，详见 [配置补全](CONFIG-COMPLETION.md)。

要启用原生计算，在 modern/profiles.yml 的对应 profile 中设置 native 段，或采用 `presets/balanced-modern` 两份配置。执行 `/kbtest modern`；已经使用modern时执行 `/mkb reload`。保留已分配给玩家的自定义 profile 定义，原子保存与严格校验仍生效。狂暴连击、死神没有专属调整。

`/mkb status` 增加三项累计计数（启动后累计，不随 reload 清零）：

- Native formula：最终成功提交的新公式次数。
- Impulse fallback：启用了 native 但回退增量模式的次数，包括正常的 PUSH/EXPLOSION。
- Formula mismatches：回退中由公式数据、强度或数值检查失败造成的次数；它是 fallback 的子集。

扩展事件 `KnockbackModifyEvent` 新增 `isNativeCalculation()`、`getFallbackReason()`。原因包括 unsupported-event、strength-mismatch、vertical-mismatch、invalid-velocity、non-finite-result；原模式及 native 成功时原因为空串。旧事件构造器保留。

已增加移动惯性、抗击退、地面上限、空中策略、连续组件、箭矢 PUSH、爆炸排除、原配置兼容和 KnockbackSync Y 所有权的回归测试。API 编译验证不能替代真人联网 PvP 测试，调手感仍应在目标核心和实际插件组合下验证。
