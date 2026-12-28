# 城镇商人

## 玩家看到的

- 走进饮马驿站，杂货铺里坐着**药铺掌柜**，铁匠棚里是**铁匠掌柜**，驿舍簿册架旁是**书铺先生**。坐店的一直在店里，不用走来。
- 走到柜台前（3 格内），掌柜按你的声望招呼一句，不用回话。
- **右键掌柜，直接打开交易界面**。那句招呼写在界面上方，看得出他待你如何；不做你生意的不开界面，只说那一句。
  - 「买货」：今天摆的货、价钱和余量。「卖货」：你身上他肯收的东西和各出几文。价钱都是按声望算好的实价。
  - 钱走铜钱银两的真实账，找零、钱不够、放不下、找不开都在界面里说。
  - 界面上方的按钮是买卖以外的事：「拿手里的当」「赎当」「磨一磨」「定打一件」「取定打的货」，这家办得了哪样就有哪样。点了关界面，接着在聊天框里谈；谈完点「买卖货物」回到界面。
- 掌柜打得死，货和钱不掉。店关三天，换一位新掌柜；同一处别的掌柜对凶手冷一档，也是三天。
- 新掌柜头一回见到杀了前任的人，招呼完会提一句前头那位，只提一回。

## 讲价

买货那页每样货有「讲价」按钮，一样货一天讲一次。成了收九成（至少便宜一文，不低过掌柜自己收这件东西的价）；不成照原价；讲崩了这件当天不卖你。

掌柜的心情一天一换：好（约三成日子）一定成；差（约三成）硬讲就崩，只有引为同道的那一档不翻脸，照原价；平常日子看他待你的话档，客气以上必成，照常的一半能成，提防的不让。心情和讲过的价存在掌柜身上（附件 `meridian_merchants:haggling`），重登、重进世界不能重讲。

看得出神色的玩家，界面上方那句招呼后面多一句神色。谁看得出由 `KeeperMoods.readBy(规则)` 登记，眼下没人看得出，等眼窍接。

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
| `wares` | 货单。四种写法：`tag` 一个物品标签下每种货一样；`brew` 炼药成品（和自己熬的同一份物品数据）；`stack` 写全组件的原版物品；`pill_formulas` 列几张丹方的 ID，每张一样货（要和炼药仓丹方数据里来路写了 `apothecary` 的那几张一致，GameTest 会核）。`price` 底价（文），`count` 每天摆几份（默认 1），`pack` 一份几件（默认 1，短箭这类按包卖），`pick` 这一项一天最多摆几样（不写就不限；标签里货多时用，免得把别的挤没），`tier` 这一项算哪一档（随便起名，给 `shares` 认；不分档就不写） |
| `shares` | 货架上各档的份额，不写就整张货单混着抽。每条写 `tiers`（哪几档合起来算）和 `min`、`max`（一天最少、最多摆几样，可只写一头）。哪一档货不够，空出的位子让给别的，架子不会缺 |
| `buys` | 收什么，排在前头的先认。三种写法：`tag` 加 `price`，一个物品标签和每件底价，另可写 `daily`（同一样东西这家一天最多收几件，要备台词 `enough`）；`refuse` 一个物品标签，明说不收（照样列在卖货那页，要备台词 `refuse`）；`tiers` 加 `percent`，收自家货单上这几档的货，按卖价的百分之几给钱，零头抹掉。钱匣里不够付的那件当天收不了 |
| `pawn` | 当铺才写：`days` 当期几日，`interest` 利钱占当价的百分之几，`takes` 收当什么（写法同 `buys`，`price` 是足色的底价） |
| `smith` | 肯替人磨兵器的铁匠才写：`whet_price` 磨一次的底价，`restore` 补回最大耐久的百分之几，`whet_ticks` 磨多久；`reforge_price`、`reforge_ticks` 是回炉的底价和时长 |
| `remarks` | 客人在界面里点到一样货时掌柜说的话，不写就不说：`tag` 认哪些货，`group` 用哪组台词（`remark.<组名>.1` 到 `.3`），排在前头的先认；哪组都没对上用 `plain` 组。新兵器把自己写进 `meridian_merchants:remark/` 下对应的标签（`edged` 有刃、`blunt` 钝器、`arrow` 箭矢、`wood` 木器、`bow` 弓弩、`armour` 护甲） |
| `patter` | 讲价和神色用哪类铺子的话：`goods` 卖货的（默认）、`fare` 吃喝的摊和店、`lodging` 住店。话是共用的，键在 `merchant.meridian_merchants.haggle.<类>.`、`mood.<类>.` 下 |
| `secondhand` | 收旧兵器的才写，不写就不看磨损、一律整价：`floor` 再破也按整价的百分之几算，`worn` 磨损过半时用哪组话（写法同 `remarks`，都没对上用 `plain`）。写了它要备台词 `worn.<组名>`（每组一句，显示在报价底下，短一点）和 `beyond`（这一件比 `till` 还贵时指条路，代替「对方的钱不够」） |
| `dear` | 一件的收价到几文算贵货，不写就没有这一说。贵货柜上付不出时，掌柜说 `beyond` 那句指条路，不用通用的「对方的钱不够」；写了它要备台词 `beyond`。不写 `dear` 的铁匠照 `secondhand` 的规矩：开张的钱匣都付不起才指路 |

台词键在 `merchant.<命名空间>.<名>.` 下：`name`、`greet.<品德段>`（`chivalrous`、`upright`、`neutral`、`crooked`、`ruthless`，五段都要写，写在交易界面上方，别太长）、`leave`、`change`（找不开零钱，交易界面和聊天框都用它，买和卖都说得通）；有当铺、磨刀、定打的还要写 `broke`（钱不够）、`cannot`（客人放不下）、`full`（掌柜自己放不下）、`poor`（掌柜没钱）。`show`、`quote.*`、`sold`、`want.*` 这些是以前聊天框买卖用的，现在不读了。

遮着脸（剧情的 `StoryEncounters.stranger`）进店，正派和中立的掌柜说一句 `merchant.meridian_merchants.talk.covered` 就不开交易界面（开着界面时蒙上脸，界面也收起），品性是 `crooked` 的照做。走近招呼之后，两回里有一回顺口提起玩家做过的一件大事：哪一件由剧情的 `StoryEncounters.talkedOf` 给出（没传开的坏事不会提），话在 `merchant.meridian_merchants.talk.<缘由键>`，所有掌柜共用。剧情新加了说得出口的事，这里要补一句（GameTest 会核）。

## 当铺

登记里写了 `pawn` 的掌柜，交易界面上方多出「拿手里的当」和「赎当」两个按钮。

- 当的是手里拿着的那一件。底价按剩下的耐久折，再按品德给价。照价当了，得钱和一张当票，原物连同附魔、耐久、里头装的东西存进当铺的账。
- 当期内拿票付本钱加利钱，赎回原物，票收走。谁拿着票都能赎。过期没赎的归铺子。
- 票丢了：品德在「正派」以上、又在这家当过三次的熟客，掌柜认得脸，多收一成也让赎，只能赎自己当的。
- 不做你生意的当铺，照样让你凭票赎当。
- 蒙着脸进当铺，凭票照样能赎；票丢了就不行，掌柜认不出是哪位熟客。
- 掌柜死了，接手的人认票；铺子关着的那几天不算在当期里。

账存在 `meridian_merchants:pawns_v1`，记在「聚落 + 哪类铺子」名下。当铺的话共用一套，键在 `merchant.meridian_merchants.pawn.` 下。

## 磨刀

驿站铁匠磨一次 30 文，磨不动的回炉 120 文。登记里写了 `smith` 的掌柜，交易界面上方多出「磨一磨」。看的是手里拿着的那件，谈妥工钱才收走。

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

兵器铺货单上分了档的兵器都收，给卖价的四分之一：木器 10 文，铁器 40，好兵器 150，定打 225（弓和轻巧的 175），上品 450。`old_weapons` 的 12 文只管货单上没有的。磨损过的按剩下的耐久折价，再破也给三成。驿站铁匠的钱匣每天开张只有 192 文，完好的定打和上品收不起，会指路去镇上；镇上陈记开张有 480 文。铺子越大，`till` 写得越大。

玩家自己合成得出的兵器不走这条：木石的写在 `buys/homemade/crude`，不收；弓弩（`buys/homemade/strung`）5 文，铁剑、铁斧、铁枪（`buys/homemade/iron`）10 文，一样一天最多三件。定价的规矩：不超过在本地铺子买齐原料的钱的六成（铁没处买，按收废铁的价算，一锭 18 文）。以后货单上添了能合成的兵器，要一并写进这几个标签。

登记写错的那一份会跳过并记一行错误，那家铺子没人，别家照常，不停服。

书铺另给人留一卷中焦残卷，不写在标签里：八脉全开、没读过、身上也没有的客人，货单末尾多这一行，价钱和架上的功法卷一样，别的客人看不见。卖 `wares/books/manuals` 的铺子都算书铺，城镇里的也有。

交易池的完整货单见 `handoff/i5-c4-c8-work/town-merchants/TRADE-POOL.md`。

## 定打

铁匠接哪些定打由 `data/<命名空间>/smith_order/<名>.json` 登记：`smiths`（哪几位铁匠接）、`result`（成品）、`materials`（用料，`item` 和 `count`）、`wage`（工钱底价）、`deposit`（定钱百分之几，默认 50）、`days`（几日后取）。下定时收料、收定钱，给一张取货条子；到日子付尾款取货。单子记在铺子名下，不过期，换掌柜照认；条子丢了本人仍能取，条子给了别人别人也能取。别的仓要登记定打、下单、查单，用 `api/SmithOrders`；要知道谁定了什么，听 `SmithOrders.COMMISSIONED`。铜钱银两不能当料，写了的那份登记开服时跳过并记日志。店里没有、市面上也买不着的料写进标签 `meridian_merchants:smith/scarce`，缺了它铁匠会说没处寻。

## 账和时间线

当铺、磨刀、定打三本账逐条读：哪一条的物品撤了、改了名，那一条原样留在存档里并记一行错误，别的照常；物品回来了又认得出。

当东西、赎回、取走定打的货，各记一笔时间线：`meridian_merchants:pawned`、`redeemed`、`order_collected`，附带 `item`（物品）和 `shop`（铺子）。平常买卖和磨刀不记；只有卖掉物品标签 `meridian_merchants:talked_about` 圈住的稀罕货记一笔 `rare_sold`（轻重 1），隔 2 到 4 日，1024 格内有人说起。同一天在同一家卖同一样只记一回。标签在本仓是空的，出稀罕货的仓自己往里填，本仓不认它们。说起时用 `timeline.meridian_merchants.deed.rare_sold`，填上物品名；想给某样东西另写一句，键在后面接 `.<仓>.<物品>`，中英都写。

每张定打单说定时记一笔 `meridian_forge:smith_commissioned`，附带 `item`、`shop`、`ordered_day`、`ready_day`。定的是军中制式的甲（铸造仓的标签 `meridian_forge:war_armour`：札甲、山文甲），另记一笔 `meridian_forge:war_armour_commissioned`，私造军甲：算没人知道，只有接活的铁匠在场，眼下只记，没有后果。两样事迹的类型 ID 用铸造仓的命名空间，数据在本仓。

## 验收

GameTest（`src/gametest`）：五段品德在正、中、邪三类掌柜那里的报价和拒绝；走近只说一句、右键开界面；界面里买卖真扣钱、真给货；钱不够、找不开、放不下、没东西可卖；开着界面时品德变坏就收窗；按游戏日补货、限量；同一天货价不变、存档编解码；旧按钮作废、点击包经 mixin 进来；掌柜入座站位和朝向；三类正式掌柜都坐饮马驿站、每档台词中英都有；当铺的当、赎、丢票、过期、换掌柜、存档；不坐店的商人照货单卖货；铁匠磨刀、回炉、不接的几样、挨打和换掌柜不丢兵器；定打的收料、定钱、尾款、丢条子、转手、名声坏了照样取货；驿站铁匠卖镖师、皮甲两套和铁臂甲、麻布衬；成包的货付一份钱拿一包；写了 `pick` 的标签每天只摆那么几样；写了份额的货架每天都守份额，哪档缺货由别的补满；驿站铁匠每天木石兵器至多两样、铁器以上至少六样、好兵器至少一样；铁匠收自家各档兵器给卖价的四分之一，没挂卖价的旧兵器十二文，钱匣付不起就不收；磨损过的兵器按耐久折价、过半的说一句缘由，整件收不起的指路去镇上、当天钱花完的不指；重启后同一天再做同价的买卖照样扣钱；账里坏了一条不连累别的；当、赎、取货、定打记进时间线；别的仓登记给驿站铁匠的单张张下得了、取得到；铁匠忙着时来的客人。
