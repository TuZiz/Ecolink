# 异步静默入账 API

`Ecolink.creditVaultQuiet(UUID request, UUID player, String username, BigDecimal amount)` 返回 `CompletableFuture<BigDecimal>`，结果为已提交的确切金额。Genlite 自动出售使用此接口，避免每次生产都触发通用到账提示。

- 与普通 Vault 使用同一主货币、账户和数据库账本。数据库读写在 Ecolink worker 执行，调用者不得在 global/region/player 调度器等待 Future。
- 单笔操作静默，普通 Vault 存款、扣款和命令通知不受影响。缓存和 Redis mutation listener 仍更新；重复请求不重复记账或通知。
- 幂等键为 `quiet-vault:<request>`，不能将同一请求号用于不同玩家、货币或金额；冲突会失败。请求号应由调用方在付款前持久化，重试保留原号。
- 金额必须为正数，且可由当前 Vault 主货币精度准确表示，不做静默舍入。用户名可空，先按 UUID 查已有账户；未开户时使用传入姓名或 UUID 字符串。
- 返回失败或超时不能被解释为“肯定未付款”，因为提交后的同步或响应也可能失败；调用方必须保留原请求核对，不能切换普通 Vault 再付一遍。
- 每次调用捕获当前 runtime，异步查身份后重新核对 runtime，防止重载后向已退役运行时发起新付款。禁用后不接受新调用。

Java/Kotlin API 使用 JDK 类型，可通过精确反射调用；不需要把 Ecolink、Kotlin 或服务端 API 打入调用插件。Genlite 声明 `softdepend: Ecolink`，并核对实际 Vault provider 所属插件，避免向另一个经济系统存款。

验证：SQLite 集成测试覆盖静默与普通操作并发排队、去重、冲突、账本条数、缓存余额与 mutation listener；真实 Redis 服务器及 Paper/Folia 游戏内显示尚未验证。

## 汇总收益与当前余额

`Ecolink.vaultBalanceSummary(UUID player, BigDecimal income)` 返回 `CompletableFuture<Map<String,String>>`，键 `amount` 为传入收益的格式化文本，`balance` 为查询时账户余额的格式化文本。两者使用同一当前runtime的Vault主货币、符号与小数位，保留BigDecimal精度，不经过double。

调用只查询账户，不入账、不重复通知；数据库在worker执行。不存在的账户或重载/禁用期间返回失败，调用方保留当前在线会话的汇总稍后再查，不将余额错误填为0，不重放付款。余额是查询快照，可能包含其他交易；不是把本次收益简单加到某个历史余额。
