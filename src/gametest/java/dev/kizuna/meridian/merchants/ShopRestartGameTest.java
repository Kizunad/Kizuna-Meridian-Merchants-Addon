package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.BUY;
import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import dev.kizuna.meridian.currency.TradeCounter;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 重启以后同一天再做一笔同价的，照样真扣钱；收了钱办不成的退得回来。关了界面重开、新开一个柜台，序号都从头数，就是重启后的样子。 */
public final class ShopRestartGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants_gametest:whetter");
    private static final int DEPOSIT = 41;

    private static Item cash() {
        return item("meridian_currency:copper_cash");
    }

    @GameTest(maxTicks = 100)
    public void theSamePurchaseAfterARestartIsPaidForAgain(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            f.carry(copper(3 * ShopFixture.BREAD));
            for (int run = 1; run <= 2; run++) {
                // 关了界面重开，选货的序号从头数。
                TradeCounter.dismiss(f.player, f.keeper);
                int before = f.carried(cash());
                long price = f.price(BUY, Items.BREAD);
                f.buy(Items.BREAD);
                test.assertTrue(price > 0 && f.carried(cash()) == before - price && f.carried(Items.BREAD) == run,
                        "第 " + run + " 笔钱货不对：剩 " + f.carried(cash()) + " 文，面包 " + f.carried(Items.BREAD));
            }
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theSameDepositAfterARestartIsPaidAgain(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(new ItemStack(Items.IRON_INGOT, 140), new ItemStack(Items.LEATHER, 4), copper(200));
            for (int run = 1; run <= 2; run++) {
                var counter = new ShopCounter();
                f.press(counter, ShopCounter.ORDER);
                f.press(counter, ShopCounter.COMMISSION);
                test.assertTrue(f.carried(cash()) == 200 - run * DEPOSIT && f.carried(OrderSlip.ITEM) == run,
                        "第 " + run + " 张单子的定钱没收对，剩 " + f.carried(cash()) + " 文");
            }
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void moneyTakenForNothingComesBack(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(copper(50));
            test.assertTrue(ShopCounter.refund(f.player, f.keeper, 20), "没退成");
            test.assertTrue(f.carried(cash()) == 70 && f.stocked(cash()) == ShopFixture.TILL - 20, "退的数不对");
            test.assertFalse(ShopCounter.refund(f.player, f.keeper, 1000), "掌柜没这么多钱也说退了");
            test.assertTrue(f.carried(cash()) == 70 && f.stocked(cash()) == ShopFixture.TILL - 20, "没退成却动了钱");
        }
        test.succeed();
    }
}
