# 仓库协作约定

- 本仓负责 Minecraft Java 版 26.2 的城镇商人：坐店掌柜在哪座聚落入座、卖什么收什么、每天补货，以及买卖的对话框。声望价码规则归剧情（`MerchantStanding`、`MerchantStandings`），钱货结算归铜钱银两，掌柜身体归生人，铺面归野外房屋。
- 商人类型、货单、收货单都是数据（`data/<命名空间>/merchant/*.json` 和物品标签）。加商人、加货不改代码。
- Meridian 各附属按完整装配运行；不得添加缺少必需附属时的替代路径、降级或可选依赖判断。
- 掌柜的台词、旁白交 Gemini 4（`handoff/i5-c4-c8-work/gemini-lore.py`，人物卡见 `handoff/town-merchants-text/MERCHANT-CARDS.md`），界面文字（按钮、价格行）自己写。台词里不出现数字、折扣和机制词。
- 简体中文沟通、文档与函数内意图注释；公开标识符用英文。
- 文档唯一编辑源为 `docs/wiki/`，README 仅作入口。
- 未获授权不提交、推送或远端建仓。许可为 PolyForm Noncommercial 1.0.0。

## 构建和测试

构建、测试一律走工作区的 `kz`（`~/Code/Kizuna-remote-session/scripts/kz`），不直接运行 `./gradlew`。本仓还没进 Framework 的 `scripts/assembly.json` 时，用 `KZ_MANIFEST` 指向加了本仓的清单副本。

- 单测、构建和服务端 GameTest：`kz test ~/Code/Kizuna-Meridian-Merchants-Addon --with <剧情的 worktree>`
