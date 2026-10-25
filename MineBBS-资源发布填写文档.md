# MineBBS 资源发布填写文档：Ecolink

> 目标页面：https://www.minebbs.com/resources/categories/75/add  
> 说明：该页面需要登录，无法直接读取真实表单字段。下面按 MineBBS/XenForo 资源发布常见字段整理，直接复制对应内容填写即可。

## 1. 基础信息

### 资源标题
Ecolink - 异步多货币经济插件 | Vault兼容 | SQLite/PostgreSQL/MySQL | Folia支持

### 资源标语 / 简短描述
面向 Paper / Spigot / Folia 的异步经济插件，支持多货币、Vault 主货币兼容、幂等充值、商品系统、CMI/EssentialsX 迁移与多数据库存储。

### 分类
Java版服务器资源 / 服务器插件 / 服务端插件

### 前缀 / 标签建议
原创、免费、插件、经济、Vault、Folia、SQLite、MySQL、PostgreSQL、PlaceholderAPI、Redis、多货币

### 当前版本
0.1.0-SNAPSHOT

### 支持服务端
Paper、Spigot、Folia

### 支持版本
建议 Minecraft 1.20+ 服务端环境。

### Java 要求
Java 21

### 依赖说明
- 必需：无硬性前置依赖。
- 可选：Vault、PlaceholderAPI、Redis。
- 如果需要 `/money`、`/balance`、`/pay`、`/baltop` 兼容 Vault 经济命令，需要安装 Vault。
- 不安装 Vault 时，`/el` 多货币核心功能仍可运行。

### 下载文件
Ecolink-0.1.0-SNAPSHOT.jar

### 本地构建文件路径
`D:\codex\Ecolink\build\libs\Ecolink-0.1.0-SNAPSHOT.jar`

### 文件校验
SHA256：`FBAB1378E83E72F71FD3F6B46A4BD4F590C04ACB1A41FCF068A75AC3D1909B04`

---

## 2. 资源正文（BBCode 版，适合直接粘贴）

[HEADING=2]Ecolink 是什么？[/HEADING]

Ecolink 是一个面向 [B]Paper / Spigot / Folia[/B] 的异步经济插件，核心目标是给服务器提供更稳定、可迁移、可扩展的经济系统。

它支持本地 SQLite 开箱即用，也支持 PostgreSQL / MySQL 作为生产环境存储；同时可以通过 Vault 暴露主货币经济接口，方便 TradeMe 等依赖 Vault 经济的插件调用。

[HEADING=2]核心特性[/HEADING]

[LIST]
[*][B]异步经济读写[/B]：余额查询、流水、迁移、排行榜等数据库操作走异步线程池，避免主线程阻塞。
[*][B]多货币模型[/B]：支持 coins、gems、tokens 等多货币配置，可控制是否允许转账、是否显示、是否参与排行榜、是否作为 Vault 主货币。
[*][B]Vault 兼容[/B]：安装 Vault 后可提供 `/money`、`/balance`、`/pay`、`/baltop` 等主货币命令，并注册 Vault Economy Provider。
[*][B]Folia 兼容[/B]：主线程边界通过调度器处理，插件声明 `folia-supported: true`。
[*][B]幂等充值[/B]：支持事务号去重，适合商城、Webhook、人工补单等场景。
[*][B]商品系统[/B]：独立 `shop.yml` 配置商品，购买后可执行控制台命令发放奖励。
[*][B]数据迁移[/B]：支持从 CMI、EssentialsX 导入经济数据，并支持迁移到远端 PostgreSQL / MySQL。
[*][B]语言系统[/B]：内置中文与英文语言文件，消息使用 MiniMessage 格式。
[/LIST]

[HEADING=2]数据库支持[/HEADING]

[LIST]
[*][B]SQLite[/B]：默认开箱即用，适合单服或测试服。
[*][B]PostgreSQL[/B]：推荐生产环境使用，跨服和审计场景更稳定。
[*][B]MySQL[/B]：兼容已有 MySQL 基础设施。
[/LIST]

[HEADING=2]主要命令[/HEADING]

[HEADING=3]多货币命令[/HEADING]

[CODE]
/el me
/el buy <商品>
/el top <货币> [页码]
/el pay <玩家> <货币> <数量>
/el create <货币>
/el give <玩家> <货币> <数量>
/el set <玩家> <数量> [货币]
/el add <玩家> <数量> [货币]
/el take <玩家> <数量> [货币]
/el reset <玩家> <货币>
/el delete <货币>
/el ledger [玩家] [货币] [页码]
/el recharge <玩家> <货币> <数量> <事务号> [来源标签...]
/el migrate <cmi|essentials|all|storage> [overwrite]
/el currencies
/el reload
[/CODE]

[HEADING=3]Vault 主货币命令[/HEADING]

安装并启用 Vault 后可用：

[CODE]
/money
/money <玩家>
/money pay <玩家> <数量>
/money top [页码]
/money give <玩家> <数量>
/money set <玩家> <数量>
/money take <玩家> <数量>
/balance [玩家]
/pay <玩家> <数量>
/baltop [页码]
[/CODE]

[HEADING=2]权限节点[/HEADING]

[CODE]
ecolink.pay              默认玩家可用
ecolink.balance.others   默认 OP
ecolink.ledger           默认 OP
ecolink.ledger.others    默认 OP
ecolink.recharge         默认 OP
ecolink.migrate          默认 OP
ecolink.admin            默认 OP
[/CODE]

[HEADING=2]安装方法[/HEADING]

[LIST=1]
[*]将 `Ecolink-0.1.0-SNAPSHOT.jar` 放入服务器 `plugins` 文件夹。
[*]确认服务端使用 Java 21。
[*]启动服务器生成配置文件。
[*]按需安装 Vault / PlaceholderAPI / Redis。
[*]如需生产环境数据库，将 `config.yml` 中的 `storage.type` 改为 `postgresql` 或 `mysql` 并填写连接信息。
[*]执行 `/el reload` 或重启服务器加载配置。
[/LIST]

[HEADING=2]默认配置文件[/HEADING]

插件会生成：

[LIST]
[*]`config.yml`：核心配置、数据库、多货币、兼容设置、迁移设置。
[*]`shop.yml`：商品配置。
[*]`lang/zh_CN.yml`、`lang/en_US.yml`：语言文件。
[/LIST]

[HEADING=2]注意事项[/HEADING]

[LIST]
[*]如果你需要让 TradeMe 等插件识别 Ecolink 作为经济插件，请安装 Vault。
[*]`/money` 系列命令只处理 `vault-primary: true` 的主货币。
[*]删除货币会禁用该货币并清理对应余额、流水、充值数据，执行前请确认备份。
[*]跨服环境建议使用 PostgreSQL / MySQL，并按需启用 Redis 通知。
[/LIST]

---

## 3. 更新日志 / 首发说明

### 0.1.0-SNAPSHOT

[LIST]
[*]新增异步多货币经济核心。
[*]新增 Vault Economy Provider 兼容。
[*]新增 `/money`、`/balance`、`/pay`、`/baltop` 主货币命令。
[*]新增 `/el` 多货币管理、充值、流水、排行榜、迁移命令。
[*]新增 SQLite / PostgreSQL / MySQL 存储支持。
[*]新增 CMI / EssentialsX 经济数据导入。
[*]新增独立 `shop.yml` 商品系统。
[*]新增中英文 MiniMessage 语言文件。
[*]优化 TradeMe 加载顺序兼容。
[*]修复运行时变更并发时删除货币可能产生半删状态的问题。
[/LIST]

---

## 4. MineBBS 表单逐项填写建议

| 表单项 | 建议填写 |
| --- | --- |
| 标题 | Ecolink - 异步多货币经济插件 | Vault兼容 | SQLite/PostgreSQL/MySQL | Folia支持 |
| 简短介绍 | 面向 Paper / Spigot / Folia 的异步经济插件，支持多货币、Vault、幂等充值、商品系统和数据迁移。 |
| 分类 | Java版服务器资源 / 服务器插件 / 服务端插件 |
| 标签 | 经济, Vault, Folia, SQLite, MySQL, PostgreSQL, PlaceholderAPI, Redis, 多货币 |
| 当前版本 | 0.1.0-SNAPSHOT |
| 支持版本 | 1.20+ |
| Java 版本 | Java 21 |
| 依赖 | Vault 可选，PlaceholderAPI 可选，Redis 可选 |
| 下载文件 | Ecolink-0.1.0-SNAPSHOT.jar |
| 外部链接 | 如没有项目主页，可留空 |
| 价格 | 免费 |

---

## 5. 发布前检查清单

- [ ] 确认上传 jar 为 `D:\codex\Ecolink\build\libs\Ecolink-0.1.0-SNAPSHOT.jar`
- [ ] 确认 MineBBS 分类为服务器插件分类
- [ ] 确认是否要把版本号从 `0.1.0-SNAPSHOT` 改成正式版 `0.1.0`
- [ ] 确认是否声明原创 / 免费
- [ ] 确认是否补充截图、配置示例或命令截图
- [ ] 确认服务端实际使用 Java 21
