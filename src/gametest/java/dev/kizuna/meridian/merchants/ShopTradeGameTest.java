package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.BUY;
import static dev.kizuna.meridian.currency.MerchantOffers.Page.SELL;
import static dev.kizuna.meridian.merchants.ShopFixture.BREAD;
import static dev.kizuna.meridian.merchants.ShopFixture.BREAD_STOCK;
import static dev.kizuna.meridian.merchants.ShopFixture.TILL;
import static dev.kizuna.meridian.merchants.ShopFixture.WOOL;
import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.currency.TradeRejected.Reason;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.merchants.api.KeeperMoods;
import dev.kizuna.meridian.story.server.MerchantStanding.Tone;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 买卖真扣钱、真给货；按游戏日补货、限量；同一天货和价不变，存档读回来一样。 */
public final class ShopTradeGameTest {
    private static final int PURSE = 150;
    private static final int SHORT = 50;
    private static final long DAY = 24_000L;

    @GameTest(maxTicks = 100)
    public void buyingPaysRealCoinsAndHandsOverTheGoods(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var cash = item("meridian_currency:copper_cash");
            f.carry(copper(PURSE));
            f.buy(Items.BREAD);
            test.assertTrue(f.carried(cash) == PURSE - BREAD && f.carried(Items.BREAD) == 1,
                    "买下以后钱货不对：铜钱 " + f.carried(cash) + "，面包 " + f.carried(Items.BREAD));
            test.assertTrue(f.stocked(cash) == TILL + BREAD && f.stocked(Items.BREAD) == BREAD_STOCK - 1,
                    "掌柜那边钱货不对：铜钱 " + f.stocked(cash) + "，面包 " + f.stocked(Items.BREAD));
            // 钱不够：一文不动，货也不动。
            test.assertTrue(f.refused(BUY, Items.BREAD).reason() == Reason.FUNDS, "钱不够，缘由不对");
            test.assertTrue(f.carried(cash) == SHORT && f.carried(Items.BREAD) == 1
                    && f.stocked(Items.BREAD) == BREAD_STOCK - 1, "钱不够也成交了：铜钱 " + f.carried(cash));
        }
        test.succeed();
    }

    /** 只带一贯也买得成便宜货：掌柜解开钱串数出货钱，剩下的归客人，钱匣一文不出。 */
    @GameTest(maxTicks = 100)
    public void oneStringBuysBreadAndTheRestComesBackLoose(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var cash = item("meridian_currency:copper_cash");
            var string = item("meridian_currency:cash_string");
            f.carry(new ItemStack(string));
            f.buy(Items.BREAD);
            test.assertTrue(f.carried(string) == 0 && f.carried(cash) == 1_000 - BREAD && f.carried(Items.BREAD) == 1,
                    "客人手里不对：铜钱 " + f.carried(cash));
            test.assertTrue(f.stocked(cash) == TILL + BREAD && f.stocked(string) == 0,
                    "钱匣不对：铜钱 " + f.stocked(cash));
        }
        test.succeed();
    }

    /** 找不开、客人放不下：各说各的缘由，钱货不动。 */
    @GameTest(maxTicks = 100)
    public void noChangeOrNoRoomLeavesEverythingInPlace(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            // 一贯钱掌柜能当场解开，银锭不能。
            f.carry(new ItemStack(item("meridian_currency:silver_sycee")));
            test.assertTrue(f.refused(BUY, Items.BREAD).reason() == Reason.CHANGE, "一锭银买一百文的面包，钱匣找不开");
            f.carry(new ItemStack(item("meridian_currency:silver_fragment"), 2));
            var bag = f.player.getInventory();
            for (int slot = 1; slot < Inventory.INVENTORY_SIZE; slot++) {
                bag.setItem(slot, new ItemStack(Items.DIRT, 64));
            }
            var full = f.refused(BUY, Items.BREAD);
            test.assertTrue(full.reason() == Reason.SPACE && full.full() == TradeRejected.Full.PAYER,
                    "客人放不下，缘由不对 " + full.reason() + "/" + full.full());
            test.assertTrue(f.stocked(Items.BREAD) == BREAD_STOCK && f.carried(Items.BREAD) == 0, "没成交货却动了");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void sellingTakesTheGoodsAndPaysFromTheTill(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var cash = item("meridian_currency:copper_cash");
            var wool = Items.WOOL.white();
            f.carry(new ItemStack(Items.DIRT), new ItemStack(wool, 2));
            test.assertTrue(f.view().stock().sell().size() == 1, "不收的东西也摆上了卖货页");
            test.assertTrue(f.price(SELL, wool) == WOOL, "收价不对 " + f.price(SELL, wool));
            f.sell(wool);
            test.assertTrue(f.carried(cash) == WOOL && f.carried(wool) == 1, "卖了以后钱货不对");
            test.assertTrue(f.stocked(cash) == TILL - WOOL && f.stocked(wool) == 1, "掌柜没收下货或没付钱");
            f.sell(wool);
            test.assertTrue(f.view().stock().sell().isEmpty(), "卖光了还摆在卖货页上");
            // 钱匣付不起整堆的钱。
            f.carry(new ItemStack(wool, 64));
            try {
                f.quote(SELL, wool, 64);
                test.fail("掌柜付不起也开了价");
            } catch (TradeRejected poor) {
                test.assertTrue(poor.reason() == Reason.FUNDS, "掌柜钱不够，缘由不对 " + poor.reason());
            }
        }
        test.succeed();
    }

    /** 走近只说一句、不给按钮；右键开界面，同一句写在界面上方，不在聊天框里再说一遍。 */
    @GameTest(maxTicks = 100)
    public void walkingUpGetsOneLineAndTheWindowShowsIt(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            String line = f.kind.key() + "greet.neutral";
            f.greet();
            test.assertTrue(f.said().equals(java.util.List.of(line)) && f.step() == -1 && !f.trading(),
                    "走近不止说了一句：" + f.keys());
            var open = f.visit().orElseThrow();
            test.assertTrue(open.greeting().getContents() instanceof TranslatableContents said && said.getKey().equals(line),
                    "界面上方不是那句招呼：" + open.greeting());
            test.assertTrue(f.said().size() == 1, "开了界面又在聊天框里说了一遍：" + f.keys());
            test.assertTrue(open.buttons().isEmpty(), "这家没有别的事可办，却摆了按钮：" + open.buttons());
        }
        test.succeed();
    }

    @GameTest(maxTicks = 400)
    public void restocksOncePerGameDayAndSellsOutWithinADay(GameTestHelper test) {
        var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0);
        var cash = item("meridian_currency:copper_cash");
        f.carry(copper(64), copper(64), copper(64), copper(64), copper(64));
        f.confirm(f.quote(BUY, Items.BREAD, BREAD_STOCK));
        test.assertTrue(f.stocked(Items.BREAD) == 0 && f.carried(Items.BREAD) == BREAD_STOCK, "三件面包没卖完");
        test.assertTrue(f.row(BUY, Items.BREAD).orElseThrow().availableLots() == 0, "卖完的面包还能买");
        // 同一天再搭话：不补货。
        f.visit();
        test.assertTrue(f.stocked(Items.BREAD) == 0, "同一天又补了货");
        var server = f.level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "time add " + DAY);
        test.runAfterDelay(1, () -> {
            f.visit();
            test.assertTrue(f.stocked(Items.BREAD) == BREAD_STOCK, "第二天没补货：面包 " + f.stocked(Items.BREAD));
            test.assertTrue(f.stocked(cash) == TILL, "第二天钱匣没回到登记的文数：" + f.stocked(cash));
            f.close();
            test.succeed();
        });
    }

    @GameTest(maxTicks = 100)
    public void sameDaySameLotsAndTheLedgerSurvivesSaving(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            long day = TownShops.day(f.level);
            var first = ShopGoods.today(f.kind, f.keeper.getUUID(), day);
            var again = ShopGoods.today(f.kind, f.keeper.getUUID(), day);
            test.assertTrue(first.size() == again.size(), "同一天摆的样数变了");
            for (int i = 0; i < first.size(); i++) {
                test.assertTrue(ItemStack.matches(first.get(i).stack(), again.get(i).stack())
                        && first.get(i).price() == again.get(i).price(), "同一天摆的货或底价变了");
            }
            var shops = TownShops.get(f.level);
            var before = shops.shop(f.keeper.getUUID()).orElseThrow();
            var codec = TownShops.TYPE.codec();
            var saved = codec.encodeStart(JsonOps.INSTANCE, shops).getOrThrow();
            var loaded = codec.parse(JsonOps.INSTANCE, saved).getOrThrow();
            test.assertTrue(loaded.shop(f.keeper.getUUID()).equals(Optional.of(before)),
                    "存档读回来坐店记录不一样：" + loaded.shop(f.keeper.getUUID()) + " / " + before);
            test.assertTrue(before.stocked() == day, "入座当天没记开张日");
        }
        test.succeed();
    }

    /** 旧按钮作废；点击走原版自定义点击包，经本仓的 mixin 进来。 */
    @GameTest(maxTicks = 100)
    public void staleButtonsExpireAndClicksArriveThroughThePacket(GameTestHelper test) {
        try (var f = new ShopFixture(test, Identifier.parse("meridian_merchants_gametest:pawner"), 0)) {
            f.press(ShopCounter.PAWN);
            long first = f.step();
            var again = new ShopCounter.Selection(f.keeper.getUUID().toString(), first, ShopCounter.PAWN);
            new ServerboundCustomClickActionPacket(ShopCounter.ACTION, Optional.of(again.payload()))
                    .handle(f.player.connection);
            long second = f.step();
            test.assertTrue(second > first, "点击包没进到柜台");
            test.assertTrue(f.counter().choose(f.player, again).isPresent() && f.step() == second, "旧按钮还能点");
            // 谈完当回头看货：开的是交易界面，旧按钮跟着作废。
            f.press(ShopCounter.TRADE);
            test.assertTrue(f.trading() && f.step() == -1, "「买卖货物」没打开交易界面");
        }
        test.succeed();
    }

    // ---- 正式登记的三家铺子：右键掌柜直接开交易窗，不先进对话 ----

    @GameTest
    public void rightClickingTheApothecaryOpensTheTradeWindow(GameTestHelper test) {
        opensOnRightClick(test, "apothecary");
    }

    @GameTest
    public void rightClickingTheWeaponsmithOpensTheTradeWindow(GameTestHelper test) {
        opensOnRightClick(test, "weaponsmith");
    }

    @GameTest
    public void rightClickingTheBooksellerOpensTheTradeWindow(GameTestHelper test) {
        opensOnRightClick(test, "bookseller");
    }

    private static void opensOnRightClick(GameTestHelper test, String shop) {
        try (var f = new ShopFixture(test, net.minecraft.resources.Identifier.fromNamespaceAndPath(
                MerchantsMod.MOD_ID, shop), 0)) {
            test.assertFalse(f.trading(), shop + "：还没右键就开着界面");
            var open = f.rightClick();
            test.assertTrue(open.isPresent(), shop + "：右键掌柜没把交易界面发给客人，聊天框里是 " + f.keys());
            test.assertTrue(f.trading(), shop + "：发了界面，服务端却没记着这桩买卖");
            test.assertTrue(f.step() == -1, shop + "：右键以后进了对话框");
            var shelf = f.view().stock().buy();
            test.assertFalse(shelf.isEmpty(), shop + "：界面开了，一样货也没有");
            test.assertTrue(shelf.stream().allMatch(row -> row.price().units() > 0), shop + "：有货没标价");
        }
        test.succeed();
    }

    private static final int CUT = 90;

    /** 把掌柜今天的心情定死，讲过的价清掉。 */
    private static void mood(ShopFixture f, Haggling.Mood mood) {
        f.keeper.setAttached(Haggling.TODAY, new Haggling(TownShops.day(f.level), mood, java.util.Map.of()));
    }

    /** 右键开窗，对面包讲一次价（走真的包），返回掌柜答的那句的键；没答为空。 */
    private static String haggle(ShopFixture f) {
        var open = f.visit().orElseThrow();
        int index = 0;
        while (!open.stock().buy().get(index).goods().is(Items.BREAD)) {
            index++;
        }
        f.connection.packets().clear();
        new net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket(
                new dev.kizuna.meridian.currency.TradeWire.Haggle(open.session(), open.stock().version(), index))
                .handle(f.player.connection);
        return f.connection.packets().stream()
                .filter(net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket.class::isInstance)
                .map(packet -> ((net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket) packet).payload())
                .filter(dev.kizuna.meridian.currency.TradeWire.Reply.class::isInstance)
                .map(dev.kizuna.meridian.currency.TradeWire.Reply.class::cast).findFirst().orElseThrow().remark()
                .map(said -> ((TranslatableContents) said.getContents()).getKey()).orElse("");
    }

    @GameTest(maxTicks = 100)
    public void aGoodMoodAlwaysGivesATenthOffOnceADay(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var cash = item("meridian_currency:copper_cash");
            f.carry(copper(PURSE));
            mood(f, Haggling.Mood.GOOD);
            String said = haggle(f);
            test.assertTrue(said.contains(".haggle.goods.won."), "心情好没讲成：" + said);
            f.visit();
            test.assertTrue(f.price(BUY, Items.BREAD) == CUT, "讲成了价没降：" + f.price(BUY, Items.BREAD));
            // 关了窗重开再讲，不算，价不接着降。
            test.assertTrue(haggle(f).isEmpty(), "一天讲了两次");
            f.visit();
            f.buy(Items.BREAD);
            test.assertTrue(f.carried(cash) == PURSE - CUT, "没按讲下来的价收钱：" + f.carried(cash));
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void pushingASourKeeperLosesTheWareForTheDay(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            f.carry(copper(PURSE));
            mood(f, Haggling.Mood.SOUR);
            String said = haggle(f);
            test.assertTrue(said.contains(".haggle.goods.blown."), "心情差硬讲没崩：" + said);
            f.visit();
            test.assertTrue(f.refused(BUY, Items.BREAD).reason() == Reason.GOODS, "讲崩了还卖");
            test.assertTrue(f.carried(Items.BREAD) == 0 && f.stocked(Items.BREAD) == BREAD_STOCK, "讲崩了货动了");
            // 别的客人照卖；存档读回来还记着。
            var ops = f.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var saved = Haggling.CODEC.encodeStart(ops, f.keeper.getAttached(Haggling.TODAY)).getOrThrow();
            var back = Haggling.CODEC.parse(ops, saved).getOrThrow();
            test.assertTrue(back.done().size() == 1 && back.outcome(java.util.UUID.randomUUID(), 0).isEmpty()
                    && back.equals(f.keeper.getAttached(Haggling.TODAY)), "讲崩的记录存不住，或者连累了别人");
            // 隔天作废。
            test.assertTrue(Haggling.today(f.keeper, TownShops.day(f.level) + 1).done().isEmpty(), "隔天还不卖");
        }
        test.succeed();
    }

    /** 吃喝的摊、住店的各说各的：登记里写哪类就用哪类的话。 */
    @GameTest
    public void eachKindOfShopHagglesInItsOwnWords(GameTestHelper test) {
        for (var patter : java.util.Map.of("fare", "meridian_merchants_gametest:cookshop", "lodging",
                "meridian_merchants_gametest:hostel").entrySet()) {
            try (var f = new ShopFixture(test, Identifier.parse(patter.getValue()), 0)) {
                f.carry(copper(PURSE));
                mood(f, Haggling.Mood.SOUR);
                String said = haggle(f);
                test.assertTrue(said.contains(".haggle." + patter.getKey() + ".blown."), patter.getValue() + " 说的是 " + said);
                mood(f, Haggling.Mood.GOOD);
                said = haggle(f);
                test.assertTrue(said.contains(".haggle." + patter.getKey() + ".won."), patter.getValue() + " 说的是 " + said);
            }
        }
        test.succeed();
    }

    /** 登记写坏的只跳过它自己：别家照常登记上。正式的登记一份也不许坏，坏了这条就红。 */
    @GameTest
    public void aBrokenRegistrationIsSkippedAlone(GameTestHelper test) {
        var broken = java.util.Set.of(Identifier.parse("meridian_merchants_gametest:broken_share"),
                Identifier.parse("meridian_merchants_gametest:broken_patter"));
        test.assertTrue(MerchantKinds.skipped().equals(broken), "跳过的登记对不上：" + MerchantKinds.skipped());
        test.assertTrue(broken.stream().allMatch(id -> MerchantKinds.get(id).isEmpty())
                && MerchantKinds.get(ShopFixture.NEUTRAL).isPresent(), "写坏的登记上了，或者连累了别家");
        test.succeed();
    }

    @GameTest
    public void standingDecidesOnOrdinaryDaysAndOnlyReadersSeeTheMood(GameTestHelper test) {
        var even = Haggling.Mood.EVEN;
        test.assertTrue(Haggling.settle(even, Tone.WARM, 99) == Haggling.Outcome.WON
                && Haggling.settle(even, Tone.WARY, 0) == Haggling.Outcome.HELD
                && Haggling.settle(Haggling.Mood.SOUR, Tone.KINDRED, 0) == Haggling.Outcome.HELD, "声望档没管用");
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            mood(f, Haggling.Mood.SOUR);
            test.assertTrue(f.visit().orElseThrow().greeting().getSiblings().isEmpty(), "看不出神色的人看见了神色");
            var reader = f.player.getUUID();
            KeeperMoods.readBy(player -> player.getUUID().equals(reader));
            try {
                test.assertTrue(f.visit().orElseThrow().greeting().getSiblings().stream()
                        .anyMatch(part -> part.getContents() instanceof TranslatableContents said
                                && said.getKey().contains(".mood.goods.sour.")), "看得出神色的人没看见");
            } finally {
                KeeperMoods.readBy(player -> false);
            }
        }
        test.succeed();
    }
}
