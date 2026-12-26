# 城镇商人

## 玩家看到的

- 走进饮马驿站，杂货铺里坐着**药铺掌柜**，铁匠棚里是**铁匠掌柜**，驿舍簿册架旁是**书铺先生**。坐店的一直在店里，不用走来。
- 走到柜台前（3 格内），掌柜按你的声望招呼一句，不用回话。
- **右键掌柜，直接打开交易界面**。那句招呼写在界面上方，看得出他待你如何；不做你生意的不开界面，只说那一句。
  - 「买货」：今天摆的货、价钱和余量。「卖货」：你身上他肯收的东西和各出几文。价钱都是按声望算好的实价。
  - 钱走铜钱银两的真实账，找零、钱不够、放不下、找不开都在界面里说。
  - 界面上方的按钮是买卖以外的事：「拿手里的当」「赎当」「磨一磨」「定打一件」「取定打的货」，这家办得了哪样就有哪样。点了关界面，接着在聊天框里谈；谈完点「买卖货物」回到界面。
- 掌柜打不得也伤不着（动手的后果第二刀和黑店一起定）。

## 声望怎么算价

照剧情的声望价码规则（`dev.kizuna.meridian.story.server.MerchantStanding`），所有卖东西的人共用：

| 掌柜品性 | 侠义 | 偏正 | 中立 | 偏邪 | 邪极 |
|---|---|---|---|---|---|
| 正派（药铺、书肆） | ×0.8 | ×0.9 | ×1.0 | ×1.3 | 不做 |
| 中立（兵器铺） | ×1.1 | ×1.0 | ×1.0 | ×1.0 | ×1.1 |
| 邪派（黑店，第二刀） | 不做 | ×1.3 | ×1.0 | ×0.9 | ×0.8 |

- 再乘村子口碑（掌柜 48 格内有原版村民时，取他们对你口碑的平均）和人物好感（重要人物，以后接江湖人物附属），总倍数夹在 0.6 到 1.6。
- 掌柜收你的东西时倍数反过来用：越受待见，收价越高。
- 玩家看不到倍数，只看到掌柜的态度：五档话（引为同道、客气、照常、提防、不做），每位掌柜各有一套。

## 补货

- 每个游戏日开张一次：玩家头一回搭话或掌柜入座时，清空背囊，从货单里抽「每日样数」样摆上（每样件数照登记），钱匣补到登记的文数。前一天收进来的货一并收走。
- 今天摆哪几样只由掌柜和日子定，不另存：重进世界同一天看到的还是这几样、这个价。存档（`meridian_merchants:town_shops_v1`）只记谁坐在哪、哪天开过张。

## 登记一类商人

`data/<命名空间>/merchant/<名>.json`：

```json
{
  "leaning": "upright",
  "post": {"settlement": "meridian_wild_houses:yinma_post", "house": "general_store"},
  "daily": 7,
  "till": 192,
  "skin": "apothecary_keeper",
  "calm": "hands_behind",
  "wares": [
    {"brew": "bitter_yellow", "quality": "common", "use": "drink", "price": 60, "count": 3},
    {"tag": "meridian_merchants:wares/apothecary/dressings", "price": 25, "count": 4},
    {"stack": {"id": "meridian_brewing:brew_recipe", "components": {"meridian_brewing:recipe_kind": "qi_gather"}}, "price": 200}
  ],
  "buys": [
    {"tag": "meridian_merchants:buys/herbs", "price": 3}
  ]
}
```

| 字段 | 意思 |
|---|---|
| `leaning` | 品性：`upright` 正派、`neutral` 中立、`crooked` 邪派 |
| `post` | 坐哪类聚落的哪间屋（野外房屋登记的屋名）。站位是入口往屋里两格，站不住就在屋里找最近一格。不写就是不坐店的，由别的仓用 `api.TravellingStalls` 让路上的人照这份货单做买卖 |
| `daily` | 每天摆几样。背囊 18 格，摆的样数加钱匣占的格（每 64 文一格）不要超过 18 |
| `till` | 每天钱匣补到多少文（收货从这里付） |
| `skin` | 掌柜穿哪张人物皮肤（剧情 `StorySkins` 的人物 ID），每位掌柜各一张 |
| `calm` | 掌柜不打架时摆哪种平和站姿（PA-Mobs 平和待机池的姿态名：`hands_behind`、`akimbo`、`arms_folded`、`belt`、`sleeves`），每位掌柜各一种 |
| `wares` | 货单。三种写法：`tag` 一个物品标签下每种货一样；`brew` 炼药成品（和自己熬的同一份物品数据）；`stack` 写全组件的原版物品。`price` 底价（文），`count` 每天摆几份（默认 1），`pack` 一份几件（默认 1，短箭这类按包卖），`pick` 这一项一天最多摆几样（不写就不限；标签里货多时用，免得把别的挤没） |
| `buys` | 收什么：物品标签和每件底价 |
| `pawn` | 当铺才写：`days` 当期几日，`interest` 利钱占当价的百分之几，`takes` 收当什么（写法同 `buys`，`price` 是足色的底价） |
| `smith` | 肯替人磨兵器的铁匠才写：`whet_price` 磨一次的底价，`restore` 补回最大耐久的百分之几，`whet_ticks` 磨多久；`reforge_price`、`reforge_ticks` 是回炉的底价和时长 |

台词键在 `merchant.<命名空间>.<名>.` 下：`name`、`greet.<品德段>`（`chivalrous`、`upright`、`neutral`、`crooked`、`ruthless`，五段都要写，写在交易界面上方，别太长）、`leave`、`change`（找不开零钱，交易界面和聊天框都用它，买和卖都说得通）；有当铺、磨刀、定打的还要写 `broke`（钱不够）、`cannot`（客人放不下）、`full`（掌柜自己放不下）、`poor`（掌柜没钱）。`show`、`quote.*`、`sold`、`want.*` 这些是以前聊天框买卖用的，现在不读了。

## 当铺

登记里写了 `pawn` 的掌柜，交易界面上方多出「拿手里的当」和「赎当」两个按钮。

- 当的是手里拿着的那一件。底价按剩下的耐久折，再按品德给价。照价当了，得钱和一张当票，原物连同附魔、耐久、里头装的东西存进当铺的账。
- 当期内拿票付本钱加利钱，赎回原物，票收走。谁拿着票都能赎。过期没赎的归铺子。
- 票丢了：品德在「正派」以上、又在这家当过三次的熟客，掌柜认得脸，多收一成也让赎，只能赎自己当的。
- 不做你生意的当铺，照样让你凭票赎当。
- 掌柜死了，接手的人认票；铺子关着的那几天不算在当期里。

账存在 `meridian_merchants:pawns_v1`，记在「聚落 + 哪类铺子」名下。当铺的话共用一套，键在 `merchant.meridian_merchants.pawn.` 下。

## 磨刀

正式的铁匠眼下没写 `smith`，等铁匠干活的动作进来再开；规矩先由测试商人核着。登记里写了 `smith` 的掌柜，交易界面上方多出「磨一磨」。看的是手里拿着的那件，谈妥工钱才收走。

- 肯磨的写在标签 `meridian_merchants:smith/whets`，不敢动的写在 `smith/declines`（守墓人的旧剑）。
- 磨一次算一次，和自己拿磨石磨共用生人那边的次数；次数满了只能回炉，回炉后耐久全满、次数从头算。
- 铁匠拿着兵器走到柜台十二格内最近的铁砧前干活，磨好了客人在跟前就当面还，不在就回柜台等他来拿。没有铁砧就在柜台后头磨。手臂伤了、累了的铁匠慢些。
- 交出去的兵器存在 `meridian_merchants:smith_jobs_v1`，记在铺子名下；铁匠手里那件只借外观。挨打、退档、换掌柜都不丢。
- 手上有活时，走近的人只听他说一声，忙完再走近照常招呼；赎当、取定货这时候也办，别的买卖等他忙完。
- 动作由 PA-Mobs 播：手势 `smith_take`、`smith_sight`、`smith_hand_back`，活计 `smith_whet`、`smith_reforge`。

## 加货

做物品的窗口把物品 ID 写进对应的标签，第二天就上架：

| 标签 | 掌柜 | 底价 |
|---|---|---|
| `meridian_merchants:wares/apothecary/dressings` | 药铺 | 25 文 |
| `meridian_merchants:wares/weapons/plain` / `common` / `fine` / `superior` | 兵器铺 | 40 / 160 / 600 / 1800 文 |
| `meridian_merchants:wares/weapons/forged` / `forged_light` | 兵器铺：好兵器 / 弓和轻巧的 | 900 / 700 文 |
| `meridian_merchants:wares/weapons/shields` / `bolts` | 兵器铺：藤牌一类 / 短箭，12 支一包 | 90 / 25 文 |
| `meridian_merchants:wares/armour/escort/head` / `body` / `arms` / `legs` | 兵器铺：镖行穿的 | 25 / 60 / 35 / 40 文 |
| `meridian_merchants:wares/armour/hide/head` / `body` / `arms` / `legs` | 兵器铺：皮甲 | 40 / 90 / 50 / 60 文 |
| `meridian_merchants:wares/armour/iron/arms` / `legs` | 兵器铺：铁臂甲 / 缝铁的裙衬 | 150 / 180 文 |
| `meridian_merchants:wares/books/manuals` / `readable` / `medical` | 书肆 | 800 / 120 / 300 文 |
| `meridian_merchants:buys/herbs` / `scrap_iron` / `old_weapons` / `old_books` | 收货 | 3 / 2 / 12 / 5 文 |

交易池的完整货单见 `handoff/i5-c4-c8-work/town-merchants/TRADE-POOL.md`。

## 定打

铁匠接哪些定打由 `data/<命名空间>/smith_order/<名>.json` 登记：`smiths`（哪几位铁匠接）、`result`（成品）、`materials`（用料，`item` 和 `count`）、`wage`（工钱底价）、`deposit`（定钱百分之几，默认 50）、`days`（几日后取）。下定时收料、收定钱，给一张取货条子；到日子付尾款取货。单子记在铺子名下，不过期，换掌柜照认；条子丢了本人仍能取，条子给了别人别人也能取。别的仓要登记定打、下单、查单，用 `api/SmithOrders`；要知道谁定了什么，听 `SmithOrders.COMMISSIONED`。铜钱银两不能当料，写了的那份登记开服时跳过并记日志。店里没有、市面上也买不着的料写进标签 `meridian_merchants:smith/scarce`，缺了它铁匠会说没处寻。

## 账和时间线

当铺、磨刀、定打三本账逐条读：哪一条的物品撤了、改了名，那一条原样留在存档里并记一行错误，别的照常；物品回来了又认得出。

当东西、赎回、取走定打的货，各记一笔时间线：`meridian_merchants:pawned`、`redeemed`、`order_collected`，附带 `item`（物品）和 `shop`（铺子）。平常买卖和磨刀不记。

每张定打单说定时记一笔 `meridian_forge:smith_commissioned`，附带 `item`、`shop`、`ordered_day`、`ready_day`。定的是军中制式的甲（铸造仓的标签 `meridian_forge:war_armour`：札甲、山文甲），另记一笔 `meridian_forge:war_armour_commissioned`，私造军甲：算没人知道，只有接活的铁匠在场，眼下只记，没有后果。两样事迹的类型 ID 用铸造仓的命名空间，数据在本仓。

## 验收

GameTest（`src/gametest`）：五段品德在正、中、邪三类掌柜那里的报价和拒绝；走近只说一句、右键开界面；界面里买卖真扣钱、真给货；钱不够、找不开、放不下、没东西可卖；开着界面时品德变坏就收窗；按游戏日补货、限量；同一天货价不变、存档编解码；旧按钮作废、点击包经 mixin 进来；掌柜入座站位和朝向；三类正式掌柜都坐饮马驿站、每档台词中英都有；当铺的当、赎、丢票、过期、换掌柜、存档；不坐店的商人照货单卖货；铁匠磨刀、回炉、不接的几样、挨打和换掌柜不丢兵器；定打的收料、定钱、尾款、丢条子、转手、名声坏了照样取货；驿站铁匠卖镖师、皮甲两套和铁臂甲、麻布衬；成包的货付一份钱拿一包；写了 `pick` 的标签每天只摆那么几样；重启后同一天再做同价的买卖照样扣钱；账里坏了一条不连累别的；当、赎、取货、定打记进时间线；别的仓登记给驿站铁匠的单张张下得了、取得到；铁匠忙着时来的客人。
