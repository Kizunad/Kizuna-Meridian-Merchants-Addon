package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.BREAD;
import static dev.kizuna.meridian.merchants.ShopFixture.BREAD_STOCK;
import static dev.kizuna.meridian.merchants.ShopFixture.TILL;
import static dev.kizuna.meridian.merchants.ShopFixture.WOOL;
import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import com.mojang.serialization.JsonOps;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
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
            f.greet();
            f.press(ShopCounter.LOOK);
            f.press(ShopCounter.ASK);
            f.press(ShopCounter.PAY);
            test.assertTrue(f.carried(cash) == PURSE - BREAD && f.carried(Items.BREAD) == 1,
                    "买下以后钱货不对：铜钱 " + f.carried(cash) + "，面包 " + f.carried(Items.BREAD));
            test.assertTrue(f.stocked(cash) == TILL + BREAD && f.stocked(Items.BREAD) == BREAD_STOCK - 1,
                    "掌柜那边钱货不对：铜钱 " + f.stocked(cash) + "，面包 " + f.stocked(Items.BREAD));
            test.assertTrue(f.keys().contains(f.kind.key() + "sold"), "成交没说话 " + f.keys());
            // 钱不够：一文不动，货也不动，掌柜有一句话。
            f.press(ShopCounter.NEXT);
            test.assertTrue(f.counter().lot(f.player.getUUID()) == 0, "成交以后没从头翻");
            f.press(ShopCounter.ASK);
            f.press(ShopCounter.PAY);
            test.assertTrue(f.carried(cash) == SHORT && f.carried(Items.BREAD) == 1
                    && f.stocked(Items.BREAD) == BREAD_STOCK - 1
                    && f.keys().contains(f.kind.key() + "broke"), "钱不够也成交了：铜钱 " + f.carried(cash));
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void sellingTakesTheGoodsAndPaysFromTheTill(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var cash = item("meridian_currency:copper_cash");
            f.carry(new ItemStack(Items.WOOL.white(), 2));
            f.greet();
            f.press(ShopCounter.SELL);
            test.assertTrue(f.counter().bid(f.player.getUUID()) == WOOL, "收价不对 " + f.counter().bid(f.player.getUUID()));
            f.press(ShopCounter.HAND);
            test.assertTrue(f.carried(cash) == WOOL && f.carried(Items.WOOL.white()) == 1, "卖了以后钱货不对");
            test.assertTrue(f.stocked(cash) == TILL - WOOL && f.stocked(Items.WOOL.white()) == 1, "掌柜没收下货或没付钱");
            // 包里没有他收的：说一句，不给卖。
            f.carry(new ItemStack(Items.DIRT));
            f.press(ShopCounter.SELL);
            test.assertTrue(f.keys().contains(f.kind.key() + "nothing") && f.counter().bid(f.player.getUUID()) == 0,
                    "没东西可卖也开了价");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 400)
    public void restocksOncePerGameDayAndSellsOutWithinADay(GameTestHelper test) {
        var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0);
        var cash = item("meridian_currency:copper_cash");
        f.carry(copper(64), copper(64), copper(64), copper(64), copper(64));
        f.greet();
        for (int i = 0; i < BREAD_STOCK; i++) {
            f.press(i == 0 ? ShopCounter.LOOK : ShopCounter.NEXT);
            f.press(ShopCounter.ASK);
            f.press(ShopCounter.PAY);
        }
        test.assertTrue(f.stocked(Items.BREAD) == 0 && f.carried(Items.BREAD) == BREAD_STOCK, "三件面包没卖完");
        f.press(ShopCounter.NEXT);
        test.assertTrue(f.counter().lot(f.player.getUUID()) == 1, "卖完的面包还摆着");
        // 同一天再搭话：不补货。
        f.greet();
        test.assertTrue(f.stocked(Items.BREAD) == 0, "同一天又补了货");
        var server = f.level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                "time add " + DAY);
        test.runAfterDelay(1, () -> {
            f.greet();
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
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            f.greet();
            long first = f.step();
            var look = new ShopCounter.Selection(f.keeper.getUUID().toString(), first, ShopCounter.LOOK);
            new ServerboundCustomClickActionPacket(ShopCounter.ACTION, Optional.of(look.payload()))
                    .handle(f.player.connection);
            test.assertTrue(f.counter().lot(f.player.getUUID()) == 0 && f.step() > first, "点击包没进到柜台");
            long second = f.step();
            var stale = f.counter().choose(f.player, look);
            test.assertTrue(stale.isPresent() && f.step() == second, "旧按钮还能点");
        }
        test.succeed();
    }
}
