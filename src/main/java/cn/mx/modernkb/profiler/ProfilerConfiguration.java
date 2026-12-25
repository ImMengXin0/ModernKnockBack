package cn.mx.modernkb.profiler;

import cn.mx.modernkb.api.CombatMode;
import cn.mx.modernkb.config.ClassicSettings;
import cn.mx.modernkb.config.KnockbackProfile;
import cn.mx.modernkb.config.Settings;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Effective runtime values, including inherited profile fields, without reading configuration files. */
public final class ProfilerConfiguration {
    private ProfilerConfiguration() {}

    public static Map<String, Object> snapshot(Settings settings) {
        Map<String, Object> values = new LinkedHashMap<>();
        append(values, "", Objects.requireNonNull(settings), new IdentityHashMap<>());
        return Collections.unmodifiableMap(values);
    }

    private static void append(Map<String, Object> values, String prefix, Settings settings,
                               IdentityHashMap<Settings, Boolean> visiting) {
        if (visiting.put(settings, Boolean.TRUE) != null) throw new IllegalArgumentException("Cyclic item combat settings");
        try {
            values.put(prefix + "mode.yml.mode", settings.mode().key());
            values.put(prefix + "config.yml.config-version", 1);
            values.put(prefix + "config.yml.enabled", settings.enabled());
            values.put(prefix + "config.yml.affect-other-living-entities", settings.affectOthers());
            values.put(prefix + "config.yml.respect-player-profile", settings.respectPlayerProfile());
            values.put(prefix + "config.yml.compatibility.knockbacksync", settings.preserveSyncY() ? "preserve-y" : "before-sync");
            values.put(prefix + "config.yml.bot-metadata", settings.botMetadata().stream().sorted().toList());
            settings.routes().entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(e -> values.put(prefix + "config.yml.profiles." + e.getKey(), e.getValue()));
            settings.matchups().entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(e -> values.put(prefix + "config.yml.matchups." + e.getKey(), e.getValue()));
            // Modern and item exceptions never load Classic combat.yml. Do not export placeholder defaults.
            if (settings.mode() == CombatMode.CLASSIC) classic(values, prefix, settings.classic());
            settings.profiles().entrySet().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(e -> profile(values, prefix + "profiles.yml.profiles." + e.getKey() + ".", e.getValue()));
            values.put(prefix + "item.yml.modern-items", settings.items().modernItems().stream().sorted().toList());
            values.put(prefix + "effective.item-modern.loaded", settings.items().modern() != null);
            if (settings.items().modern() != null) append(values, prefix + "item-modern.", settings.items().modern(), visiting);
        } finally {
            visiting.remove(settings);
        }
    }

    private static void classic(Map<String, Object> values, String prefix, ClassicSettings c) {
        String combat = prefix + "combat.yml.";
        values.put(combat + "hit-interval-ticks", c.hitIntervalTicks());
        values.put(combat + "rod-hit-interval-ticks", c.rodHitIntervalTicks());
        values.put(combat + "rod-melee-interval-ticks", c.rodMeleeIntervalTicks());
        values.put(combat + "rod-tuning.legacy-flight", c.rodTuning().legacyFlight());
        values.put(combat + "rod-tuning.rewind-ticks", c.rodTuning().rewindTicks());
        values.put(combat + "rod-tuning.sword-advance-ticks", c.rodTuning().swordAdvanceTicks());
        values.put(prefix + "effective.classic.rod-sword-ticks", c.effectiveRodSwordTicks());
        values.put(combat + "disable-sweep", c.disableSweep());
        values.put(combat + "protect-velocity-from-sync", c.protectVelocityFromSync());
        values.put(combat + "stop_sprint", c.stopSprint());
        values.put(combat + "jump-reset-enabled", c.jumpResetEnabled());
        values.put(combat + "jump-reset-window-ticks", c.jumpResetWindowTicks());
        values.put(combat + "click-density-enabled", c.clickDensityEnabled());
        values.put(combat + "legacy-hit-effects", c.legacyHitEffects());
        values.put(combat + "legacy-axe-damage", c.legacyAxeDamage());
        values.put(combat + "legacy-potion-effects", c.legacyPotionEffects());
        values.put(combat + "legacy-potion-damage", c.legacyPotionDamage());
        values.put(combat + "legacy-golden-apples", c.legacyGoldenApples());
        values.put(combat + "legacy-natural-regen", c.legacyNaturalRegen());
        values.put(prefix + "effective.classic.rod-hit-interval-ticks", c.effectiveRodHitTicks());
        values.put(prefix + "effective.classic.rod-melee-interval-ticks", c.effectiveRodMeleeTicks());
        values.put(combat + "damage.tools", c.damage().tools());
        values.put(combat + "damage.sharpness", c.damage().sharpness());
        values.put(combat + "damage.sprint-criticals", c.damage().sprintCriticals());
        values.put(combat + "damage.armour", c.damage().armour());
        values.put(combat + "damage.random-protection", c.damage().randomProtection());
        values.put(combat + "damage.durability", c.damage().durability());
        values.put(combat + "damage.wear-per-hit", c.damage().wearPerHit());
        values.put(combat + "defence.sword-blocking", c.defence().swordBlocking());
        values.put(combat + "defence.shield-reduction", c.defence().shieldReduction());
        values.put(combat + "defence.disable-offhand", c.defence().disableOffhand());
        values.put(combat + "defence.limit-reach", c.defence().limitReach());
        values.put(combat + "defence.survival-reach", c.defence().survivalReach());
        values.put(combat + "defence.creative-reach", c.defence().creativeReach());
        values.put(combat + "defence.hitbox-margin", c.defence().hitboxMargin());
        values.put(combat + "defence.change-pearl-cooldown", c.defence().changePearlCooldown());
        values.put(combat + "defence.pearl-cooldown-ticks", c.defence().pearlCooldownTicks());
        values.put(combat + "utilities.potion-throwing", c.utilities().potionThrowing());
        values.put(combat + "utilities.instant-fire", c.utilities().instantFire());
        values.put(combat + "utilities.fire-ticks", c.utilities().fireTicks());
        values.put(combat + "utilities.free-brewing", c.utilities().freeBrewing());
        values.put(combat + "utilities.restrict-crafting", c.utilities().restrictCrafting());
        values.put(combat + "utilities.denied-recipes", c.utilities().deniedRecipes().stream().map(Enum::name).sorted().toList());
        values.put(combat + "utilities.disable-chorus-fruit", c.utilities().disableChorusFruit());
        values.put(combat + "utilities.limit-chorus-teleport", c.utilities().limitChorusTeleport());
        values.put(combat + "utilities.chorus-distance", c.utilities().chorusDistance());
        values.put(combat + "utilities.change-chorus-food", c.utilities().changeChorusFood());
        values.put(combat + "utilities.chorus-nutrition", c.utilities().chorusNutrition());
        values.put(combat + "utilities.chorus-saturation", c.utilities().chorusSaturation());
    }

    private static void profile(Map<String, Object> values, String prefix, KnockbackProfile p) {
        values.put(prefix + "enabled", p.enabled());
        values.put(prefix + "horizontal.ground", p.groundHorizontal());
        values.put(prefix + "horizontal.air", p.airHorizontal());
        values.put(prefix + "vertical.ground", p.groundVertical());
        values.put(prefix + "vertical.air", p.airVertical());
        values.put(prefix + "modern.sprint-multiplier", p.sprintMultiplier());
        values.put(prefix + "modern.critical-multiplier", p.criticalMultiplier());
        values.put(prefix + "modern.weak-hit-multiplier", p.weakMultiplier());
        values.put(prefix + "limits.horizontal", p.maxHorizontal());
        values.put(prefix + "limits.upward", p.maxUpward());
        values.put(prefix + "limits.downward", p.maxDownward());
        var r = p.rod();
        values.put(prefix + "rod.enabled", r.enabled());
        values.put(prefix + "rod.cast-interval-ticks", r.castTicks());
        values.put(prefix + "rod.recast-delay-ticks", r.recastTicks());
        values.put(prefix + "rod.horizontal-speed-multiplier", r.horizontalSpeed());
        values.put(prefix + "rod.vertical-speed-multiplier", r.verticalSpeed());
        values.put(prefix + "rod.gravity-multiplier", r.gravityMultiplier());
        values.put(prefix + "rod.max-distance", r.maxDistance());
        values.put(prefix + "rod.max-lifetime-ticks", r.lifetimeTicks());
        values.put(prefix + "rod.impact-strength", r.impactStrength());
        var n = p.nativeSettings();
        values.put(prefix + "native.enabled", n.enabled());
        values.put(prefix + "native.horizontal-retention-ground", n.groundHorizontalRetention());
        values.put(prefix + "native.horizontal-retention-air", n.airHorizontalRetention());
        values.put(prefix + "native.vertical-retention-ground", n.groundVerticalRetention());
        values.put(prefix + "native.vertical-max-ground", n.groundVerticalMax());
        values.put(prefix + "native.air-vertical-mode", n.addAirVertical() ? "add" : "preserve");
        values.put(prefix + "native.vertical-max-air", n.airVerticalMax());
        var c = p.classic();
        values.put(prefix + "classic.horizontal-ground", c.horizontalGround());
        values.put(prefix + "classic.horizontal-air", c.horizontalAir());
        values.put(prefix + "classic.vertical-ground", c.verticalGround());
        values.put(prefix + "classic.vertical-air", c.verticalAir());
        values.put(prefix + "classic.horizontal-retention", c.horizontalRetention());
        values.put(prefix + "classic.vertical-retention", c.verticalRetention());
        values.put(prefix + "classic.sprint-horizontal", c.sprintHorizontal());
        values.put(prefix + "classic.sprint-vertical", c.sprintVertical());
        values.put(prefix + "classic.enchantment-horizontal", c.enchantmentHorizontal());
        values.put(prefix + "classic.vertical-max", c.verticalMax());
        values.put(prefix + "classic.respect-resistance", c.respectResistance());
        values.put(prefix + "classic.y-limit-enabled", c.yLimit());
        values.put(prefix + "classic.max-height", c.maxHeight());
        values.put(prefix + "classic.vertical-after-limit", c.verticalAfterLimit());
    }

    /** Definitions use YAML field names; '*' represents any effective profile name. */
    public static Map<String, String> descriptions() {
        return DESCRIPTIONS;
    }

    static Map<String, String> descriptions(Map<String, Object> values) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : values.keySet()) result.put(key, description(key));
        return Collections.unmodifiableMap(result);
    }

    public static String description(String key) {
        String normalized = key;
        while (normalized.startsWith("item-modern.")) normalized = normalized.substring("item-modern.".length());
        if (normalized.startsWith("profiles.yml.profiles.")) {
            int nameEnd = normalized.indexOf('.', "profiles.yml.profiles.".length());
            if (nameEnd >= 0) normalized = "profiles.yml.profiles.*" + normalized.substring(nameEnd);
        }
        if (normalized.startsWith("config.yml.profiles.")) return "命中类型对应的默认 KB profile；个人配置与 matchup 的优先级由运行时规则决定。";
        if (normalized.startsWith("config.yml.matchups.")) return "指定攻击类型、攻击者类别和受击者类别的 KB profile，优先于普通类型路由。";
        return DESCRIPTIONS.getOrDefault(normalized, "运行时已经验证并生效的参数。" );
    }

    private static final Map<String, String> DESCRIPTIONS;
    static {
        Map<String, String> d = new LinkedHashMap<>();
        d.put("mode.yml.mode", "该快照的战斗模式；Classic 使用目标速度，Modern 使用现代击退增量或经验证的原生公式。");
        d.put("config.yml.config-version", "配置结构版本。");
        d.put("config.yml.enabled", "该模式的 KB 修改总开关。");
        d.put("config.yml.affect-other-living-entities", "是否修改玩家与 Bot 以外的生物击退。");
        d.put("config.yml.respect-player-profile", "是否允许玩家个人分配的 profile 覆盖普通命中类型路由。");
        d.put("config.yml.compatibility.knockbacksync", "preserve-y 保留同步插件控制的 Y；before-sync 在同步插件处理前应用本插件参数。");
        d.put("config.yml.bot-metadata", "识别 Bot 的 metadata 标记列表。");
        d.put("combat.yml.hit-interval-ticks", "Classic 同一受击者共享的近战受击间隔；20 TPS 下每 tick 为 50ms。");
        d.put("combat.yml.rod-hit-interval-ticks", "Classic 鱼竿受击保护配置；实际不会短于近战受击间隔。");
        d.put("combat.yml.rod-melee-interval-ticks", "Classic 鱼竿命中后转近战的保护配置；实际取三个受击间隔的最大值。");
        d.put("combat.yml.rod-tuning.legacy-flight", "Classic 鱼竿按旧版手部出手点、散布、初速和空中重力飞行。");
        d.put("combat.yml.rod-tuning.rewind-ticks", "直接检测未命中才回看横移，0 关闭，2 仅在出杆者 ping > 50ms 且记录连续时生效。");
        d.put("combat.yml.rod-tuning.sword-advance-ticks", "本人零伤害竿接普通剑最多提前多少 tick，不缩短重复鱼竿保护。");
        d.put("effective.classic.rod-sword-ticks", "本人零伤害竿接 Classic 普通剑的最早 tick；额外受击保护仍优先。");
        d.put("combat.yml.disable-sweep", "Classic 是否关闭横扫攻击与对应横扫效果。");
        d.put("combat.yml.protect-velocity-from-sync", "Classic 是否在速度事件中保护本次已经计算出的速度，避免同步插件再次改写。");
        d.put("combat.yml.stop_sprint", "false 使用客户端 START/STOP 疾跑状态；true 接受服务端攻击后的原生疾跑重置。");
        d.put("combat.yml.jump-reset-enabled", "Classic 是否在已确认的主动跳跃窗口内保留部分水平动量；反向抵消仍受保护下限约束。");
        d.put("combat.yml.jump-reset-window-ticks", "Classic 已确认主动跳跃后允许 jump reset 的服务器 tick 窗口。");
        d.put("combat.yml.click-density-enabled", "Classic 是否按瞬时双击和最近 10 tick 的持续实体攻击选取较高的水平减退比例，最多 20%。");
        d.put("combat.yml.legacy-hit-effects", "Classic 使用旧版受击观感，过滤现代强弱击提示音和伤害指示粒子，保留正常受击反馈。");
        d.put("combat.yml.legacy-axe-damage", "Classic 对适用的普通斧头使用 1.8 基础伤害；自定义攻击属性等例外仍保留原值。");
        d.put("combat.yml.legacy-potion-effects", "Classic 使用旧版饮用和喷溅药水时长。");
        d.put("combat.yml.legacy-potion-damage", "Classic 力量每级 +130%，虚弱每级 -0.5。");
        d.put("combat.yml.legacy-golden-apples", "Classic 使用旧版普通和附魔金苹果效果。");
        d.put("combat.yml.legacy-natural-regen", "Classic 将原版自然回血改为每 80 tick 回复半颗心。");
        d.put("combat.yml.damage.tools", "调整普通剑、镐、锹和三叉戟近战基础伤害；斧头仍由 legacy-axe-damage 控制。");
        d.put("combat.yml.damage.sharpness", "玩家实际近战攻击时将锋利额外伤害补到每级 1.25 点。");
        d.put("combat.yml.damage.sprint-criticals", "符合下落暴击条件的疾跑近战补 50% 基础伤害；原生暴击不叠加。");
        d.put("combat.yml.damage.armour", "近战、弹射物及爆炸按每点护甲减伤 4%（最多 80%），并计算旧版保护附魔。");
        d.put("combat.yml.damage.random-protection", "启用 armour 时随机化保护附魔的有效点数。");
        d.put("combat.yml.damage.durability", "近战和弹射物命中时改用固定护甲耐久损耗，保留耐久附魔的减免。");
        d.put("combat.yml.damage.wear-per-hit", "启用 durability 时每件受损护甲每次消耗的耐久点数（1～64）。");
        d.put("combat.yml.defence.sword-blocking", "右键主手剑格挡，护甲前的可格挡伤害降为 (原伤害 + 1) / 2，原伤害 ≤ 1 时保持原值。保留受击反馈和击退。");
        d.put("combat.yml.defence.shield-reduction", "盾牌格挡后伤害为 (原伤害 − 1) / 2，最低为 0，保留原盾牌的格挡延迟和冷却。");
        d.put("combat.yml.defence.disable-offhand", "限制副手交换、交互、食用、射击和副手图腾，不删除物品。");
        d.put("combat.yml.defence.limit-reach", "只拒绝超过距离上限的攻击，不扩大核心的原生命中范围；Modern 物品例外除外。");
        d.put("combat.yml.defence.survival-reach", "启用 limit-reach 时非创造玩家的攻击距离上限（格）。");
        d.put("combat.yml.defence.creative-reach", "启用 limit-reach 时创造玩家的攻击距离上限（格）。");
        d.put("combat.yml.defence.hitbox-margin", "测量眼睛到目标碰撞箱最近点时，碰撞箱向各方向外扩的距离（格）；不影响鱼钩。");
        d.put("combat.yml.defence.change-pearl-cooldown", "是否替换末影珍珠的使用冷却，不改变飞行或传送伤害。");
        d.put("combat.yml.defence.pearl-cooldown-ticks", "启用 change-pearl-cooldown 时的末影珍珠冷却（0～12000 tick）。");
        d.put("combat.yml.utilities.potion-throwing", "调整喷溅药水的出手位置和初速，不改滞留药水或药效时长。");
        d.put("combat.yml.utilities.instant-fire", "接触火焰或灵魂火受伤时尝试立即点燃玩家。");
        d.put("combat.yml.utilities.fire-ticks", "启用 instant-fire 时点燃持续时间（tick）。");
        d.put("combat.yml.utilities.free-brewing", "在玩家操作无燃料酿造台时临时提供燃料。");
        d.put("combat.yml.utilities.restrict-crafting", "阻止合成清单中的产物，不移除全服配方。");
        d.put("combat.yml.utilities.denied-recipes", "启用 restrict-crafting 时限制的合成产物材质列表。");
        d.put("combat.yml.utilities.disable-chorus-fruit", "禁止食用紫颂果，优先于传送距离和食物属性设置。");
        d.put("combat.yml.utilities.limit-chorus-teleport", "改变原版紫颂果随机传送的抽样范围。");
        d.put("combat.yml.utilities.chorus-distance", "启用 limit-chorus-teleport 时的传送抽样半径（1～8 格）。");
        d.put("combat.yml.utilities.change-chorus-food", "替换原版紫颂果的营养值和饱和度。");
        d.put("combat.yml.utilities.chorus-nutrition", "启用 change-chorus-food 时紫颂果恢复的饥饿值。");
        d.put("combat.yml.utilities.chorus-saturation", "启用 change-chorus-food 时紫颂果提供的饱和度。");
        d.put("effective.classic.rod-hit-interval-ticks", "实际鱼竿受击保护 tick，取近战与鱼竿受击间隔的最大值；仅 Classic 生效。");
        d.put("effective.classic.rod-melee-interval-ticks", "通用接刀保护 tick，取近战、鱼竿、竿接刀三项的最大值；本人接剑另见 rod-sword-ticks。");
        d.put("item.yml.modern-items", "Classic 中改用现代攻击方式及 Modern KB 配置的物品列表。");
        d.put("effective.item-modern.loaded", "是否存在同批次加载的 Modern 物品例外配置；相关值以 item-modern. 前缀完整列出。");
        String p = "profiles.yml.profiles.*.";
        d.put(p + "enabled", "是否启用该 profile 的 KB 修改；此处列出的是继承 defaults 后的有效值。");
        d.put(p + "horizontal.ground", "Modern 地面水平击退增量倍率，1.0 保持原值；不是移动距离。");
        d.put(p + "horizontal.air", "Modern 空中水平击退增量倍率，1.0 保持原值。");
        d.put(p + "vertical.ground", "Modern 地面垂直击退增量倍率。");
        d.put(p + "vertical.air", "Modern 空中垂直击退增量倍率。");
        d.put(p + "modern.sprint-multiplier", "Modern 疾跑近战额外击退倍率。");
        d.put(p + "modern.critical-multiplier", "Modern 暴击近战额外击退倍率。");
        d.put(p + "modern.weak-hit-multiplier", "Modern 未满蓄力攻击的倍率端点，按蓄力比例向 1.0 插值。");
        d.put(p + "limits.horizontal", "Modern 水平击退增量上限，0 为不额外限制。");
        d.put(p + "limits.upward", "Modern 向上击退增量上限，0 为不额外限制。");
        d.put(p + "limits.downward", "Modern 向下击退增量绝对值上限，0 为不额外限制。");
        d.put(p + "rod.enabled", "启用鱼钩轨迹控制及 Classic 鱼竿 KB；关闭时恢复原版处理。");
        d.put(p + "rod.cast-interval-ticks", "相邻两次投出鱼钩的最小服务器 tick 间隔。");
        d.put(p + "rod.recast-delay-ticks", "收杆后允许下一次投出鱼钩的等待 tick。");
        d.put(p + "rod.horizontal-speed-multiplier", "所选弹道的水平初速倍率，1.0 保留基准值；Classic 旧版平抛约 1.5 格/tick。");
        d.put(p + "rod.vertical-speed-multiplier", "所选弹道的垂直初速倍率，1.0 保留基准值。");
        d.put(p + "rod.gravity-multiplier", "所选弹道的重力倍率，1.0 保留基准值，越大下落越快。");
        d.put(p + "rod.max-distance", "从抛出位置起允许的最大鱼钩飞行距离，单位为方块；0 不额外限制。");
        d.put(p + "rod.max-lifetime-ticks", "鱼钩飞行寿命 tick 上限，0 不额外限制。");
        d.put(p + "rod.impact-strength", "鱼竿命中强度；Classic 以该值除以 0.4 缩放目标向量，0.4 为完整向量。");
        d.put(p + "native.enabled", "Modern 在核对原生公式一致时重新计算推力，否则回退到增量倍率处理。");
        d.put(p + "native.horizontal-retention-ground", "Modern 原生公式分支保留命中前地面水平动量的比例。");
        d.put(p + "native.horizontal-retention-air", "Modern 原生公式分支保留命中前空中水平动量的比例。");
        d.put(p + "native.vertical-retention-ground", "Modern 原生公式分支保留命中前地面 Y 速度的比例。");
        d.put(p + "native.vertical-max-ground", "Modern 原生公式分支的地面结果 Y 速度上限。");
        d.put(p + "native.air-vertical-mode", "Modern 原生空中 Y 处理：preserve 保留，add 使用配置的空中上限。");
        d.put(p + "native.vertical-max-air", "Modern 原生空中 Y 模式为 add 时的 Y 速度上限。");
        d.put(p + "classic.horizontal-ground", "Classic 地面基础目标水平速度，不含疾跑与击退附魔附加；不是格数。");
        d.put(p + "classic.horizontal-air", "Classic 空中基础目标水平速度，不含疾跑与击退附魔附加。");
        d.put(p + "classic.vertical-ground", "Classic 地面基础目标 Y 速度。");
        d.put(p + "classic.vertical-air", "Classic 空中基础目标 Y 速度。");
        d.put(p + "classic.horizontal-retention", "Classic 命中前水平速度保留比例，0 表示覆盖旧水平动量。");
        d.put(p + "classic.vertical-retention", "Classic 命中前 Y 速度保留比例。");
        d.put(p + "classic.sprint-horizontal", "Classic 疾跑命中增加的水平速度。");
        d.put(p + "classic.sprint-vertical", "Classic 有疾跑或击退附魔水平附加时增加的 Y 速度。");
        d.put(p + "classic.enchantment-horizontal", "Classic 每级击退附魔增加的水平速度。");
        d.put(p + "classic.vertical-max", "Classic 输出 Y 速度的上限。");
        d.put(p + "classic.respect-resistance", "Classic 是否应用自定义及其他抗击退属性；下界合金护甲自身抗性始终忽略。");
        d.put(p + "classic.y-limit-enabled", "Classic 近战是否启用离地高度限制。");
        d.put(p + "classic.max-height", "Classic 离地高度超过此值时触发 Y 限制，单位为方块。");
        d.put(p + "classic.vertical-after-limit", "Classic 触发离地高度限制后采用的 Y 速度。");
        DESCRIPTIONS = Collections.unmodifiableMap(d);
    }
}
