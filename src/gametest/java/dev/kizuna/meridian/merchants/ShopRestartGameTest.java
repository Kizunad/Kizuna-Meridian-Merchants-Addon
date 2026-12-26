package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 重启以后同一天再做一笔同价的，照样真扣钱；收了钱办不成的退得回来。新开一个柜台，按钮序号从头数，就是重启后的样子。 */
public final class ShopRestartGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants_gametest:whetter");
    private static final int DEPOSIT = 41;

    private static Item cash() {
        return item("meridian_currency:copper_cash");
    }

    private static void press(GameTestHelper test, ShopCounter counter, ServerPlayer player, int... actions) {
        for (int action : actions) {
            test.assertTrue(counter.press(player, action).isEmpty(), "点选没办成：" + action);
        }
    }

    @GameTest(maxTicks = 100)
    public void theSamePurchaseAfterARestartIsPaidForAgain(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            f.carry(copper(3 * ShopFixture.BREAD));
            long[] steps = new long[2];
            for (int run = 0; run < steps.length; run++) {
                var counter = new ShopCounter();
                counter.greet(f.player, f.keeper);
                press(test, counter, f.player, ShopCounter.LOOK, ShopCounter.ASK);
                steps[run] = counter.step(f.player.getUUID());
                long price = counter.price(f.player.getUUID());
                int before = f.carried(cash());
                int bread = f.carried(Items.BREAD);
                press(test, counter, f.player, ShopCounter.PAY);
                test.assertTrue(price > 0 && f.carried(cash()) == before - price && f.carried(Items.BREAD) == bread + 1,
                        "第 " + (run + 1) + " 笔钱货不对：剩 " + f.carried(cash()) + " 文，面包 " + f.carried(Items.BREAD));
            }
            test.assertTrue(steps[0] == steps[1], "两次的序号不一样，没试到重启后撞号");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theSameDepositAfterARestartIsPaidAgain(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(new ItemStack(Items.IRON_INGOT, 140), new ItemStack(Items.LEATHER, 4), copper(200));
            for (int run = 1; run <= 2; run++) {
                var counter = new ShopCounter();
                counter.greet(f.player, f.keeper);
                press(test, counter, f.player, ShopCounter.ORDER, ShopCounter.COMMISSION);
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
