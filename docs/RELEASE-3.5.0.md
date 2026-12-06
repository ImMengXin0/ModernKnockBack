# ModernKnockBack 3.5.0

修复 Classic 近战中，玩家刚起跳对刀时偶尔被击得过高的问题。此前 jump reset 会强制叠加至少一半的起跳速度，即使 `classic.vertical-retention` 设为 `0` 也会触发。现在相同条件下，jump reset 与普通空中受击使用相同的垂直击退公式。

- 保留 jump reset 的水平走位收益、反向动量下限及 3.4.0 的高 CPS 水平减退。Modern 模式不变。
- 无需新增或重置配置。已有的 `classic.vertical-retention`、`classic.vertical-max` 和近战高度锁继续生效。

安装：用 `ModernKnockBack-3.5.0.jar` 替换旧插件 JAR，完整重启服务器。
