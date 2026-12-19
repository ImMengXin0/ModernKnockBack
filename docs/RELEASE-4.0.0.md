# ModernKnockBack-SHAPSHOT 4.0.0

本版构建与发布：[XingMC (@DevXingMC)](https://github.com/DevXingMC)

## 从 3.9.0 升级

Classic 默认启用旧版药水时长、力量与虚弱伤害、金苹果效果（#5）。旧版自然回血和以下三组可选规则默认关闭，Modern 模式不受影响。启动时检测到 OldCombatMechanics 时，这批新增规则交由它处理，避免重复计算。

要保留 3.9.0 的原版药水和金苹果效果，请在 `classic/combat.yml` 中将以下三项设为 `false`：

```yaml
legacy-potion-effects: false
legacy-potion-damage: false
legacy-golden-apples: false
```

## Classic 可选规则

- **伤害与护甲（#6）**：`damage` 可分别调整武器基础伤害、锋利、疾跑暴击、护甲减伤、保护附魔与护甲耐久。斧头仍使用独立的 `legacy-axe-damage`。
- **格挡与副手（#7）**：`defence` 支持右键剑格挡、盾牌减伤、副手限制、攻击距离上限和末影珍珠冷却。距离检查只拦截超距攻击。
- **投掷与交互（#8）**：`utilities` 支持旧版喷溅药水出手、接触火焰立即点燃、免燃料酿造、按产物限制合成，以及紫颂果的食用和传送设置。

已有配置可以沿用。更换插件后完整重启；之后修改 Classic 配置可在该模式执行 `/mkb reload`。详见 [配置说明和示例](../README.md#classiccombatyml)。

## 安装与下载

- **AutoLoader 1.1.0**：使用官方稳定通道的服务器下次启动时会检查更新，无需再放一份本体。
- **手动安装**：停服后用 `ModernKnockBack-4.0.0-SHAPSHOT.jar` 替换旧本体。文件名沿用项目命名，插件内部版本为 `4.0.0`。
- `ModernKnockBack-4.0.0-sources.zip` 为对应版本源码，`SHA256SUMS-4.0.0.txt` 包含本体与源码归档的 SHA-256 校验值。
