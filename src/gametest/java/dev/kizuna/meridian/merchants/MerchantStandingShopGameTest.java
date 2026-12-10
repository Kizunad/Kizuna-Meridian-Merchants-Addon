package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.BREAD;

import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;

/**
 * 五段品德在正、中、邪三类掌柜那里：走真实的搭话、看货、问价，核报出来的价和拒绝。
 * 底价 100 文的面包，报价就是千分比的十分之一，表里的数一眼能对。
 */
public final class MerchantStandingShopGameTest {
    /** 五段各取一个代表值：侠义、偏正、中立、偏邪、邪极。 */
    private static final List<Integer> BANDS = List.of(80, 30, 0, -40, -90);
    private static final long REFUSED = -1;
    /** 每类掌柜对五段的报价；-1 是不做。 */
    private static final List<Long> UPRIGHT = List.of(80L, 90L, 100L, 130L, REFUSED);
    private static final List<Long> NEUTRAL = List.of(110L, 100L, 100L, 100L, 110L);
    private static final List<Long> CROOKED = List.of(REFUSED, 130L, 100L, 90L, 80L);

    private static void sweep(GameTestHelper test, Identifier kind, List<Long> expected) {
        for (int band = 0; band < BANDS.size(); band++) {
            try (var f = new ShopFixture(test, kind, BANDS.get(band))) {
                f.greet();
                String where = kind.getPath() + " 品德 " + BANDS.get(band);
                if (expected.get(band) == REFUSED) {
                    test.assertTrue(f.step() == -1, where + " 该被拒却给了按钮");
                    test.assertTrue(f.keys().contains(f.kind.key() + "greet."
                            + Band.of(BANDS.get(band)).key), where + " 没说拒绝的话 " + f.keys());
                    continue;
                }
                test.assertTrue(f.step() > 0, where + " 不该被拒");
                f.press(ShopCounter.LOOK);
                test.assertTrue(f.counter().lot(f.player.getUUID()) == 0, where + " 看货没先拿面包");
                f.press(ShopCounter.ASK);
                long price = f.counter().price(f.player.getUUID());
                test.assertTrue(price == expected.get(band), where + " 报价 " + price + "，应为 " + expected.get(band)
                        + "（底价 " + BREAD + "）");
            }
        }
    }

    @GameTest(maxTicks = 100)
    public void uprightShopFavoursTheChivalrousAndTurnsAwayTheRuthless(GameTestHelper test) {
        sweep(test, ShopFixture.UPRIGHT, UPRIGHT);
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void neutralShopChargesBothExtremesMore(GameTestHelper test) {
        sweep(test, ShopFixture.NEUTRAL, NEUTRAL);
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void crookedShopIsTheMirror(GameTestHelper test) {
        sweep(test, ShopFixture.CROOKED, CROOKED);
        test.succeed();
    }

    /** 两次点选之间品德掉到正派店不做的那一段：下一步就不做了，按钮作废。 */
    @GameTest(maxTicks = 100)
    public void fallingIntoRuinMidTalkEndsTheTrade(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.UPRIGHT, 0)) {
            f.greet();
            f.press(ShopCounter.LOOK);
            f.morality(-90);
            f.counter().press(f.player, ShopCounter.ASK);
            test.assertTrue(f.step() == -1, "品德变坏以后还能接着问价");
            test.assertTrue(f.counter().press(f.player, ShopCounter.ASK).isPresent(), "作废的按钮还能点");
        }
        test.succeed();
    }
}
