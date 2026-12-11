# ModernKnockBack-SHAPSHOT 3.8.0

修复 Classic 模式下 ThePit「狂暴连击」第 5 tick 的补击被普通受击间隔拦截的问题。ThePit 通过 `withHitType(..., HitType.REGULARITY, ...)` 提交补击时，ModernKnockBack 会核对攻击者和目标，对有效的直接近战补击应用一次 Classic 击退。普通点击和鱼竿接刀继续按各自的保护间隔判定。

使用此联动的服务器，请一并安装已接入该 API 的 ThePit 版本，替换插件 JAR 后完整重启。已有配置可直接沿用。
