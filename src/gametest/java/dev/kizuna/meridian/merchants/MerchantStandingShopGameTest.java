package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.BUY;
import static dev.kizuna.meridian.merchants.ShopFixture.BREAD;

import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.story.server.RumorRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;

/**
 * 五段品德在正、中、邪三类掌柜那里：右键掌柜开交易界面，核界面里的价、上方的态度和拒绝。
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
                var open = f.visit();
                String where = kind.getPath() + " 品德 " + BANDS.get(band);
                String greeting = f.kind.key() + "greet." + Band.of(BANDS.get(band)).key;
                if (expected.get(band) == REFUSED) {
                    test.assertTrue(open.isEmpty() && !f.trading() && f.step() == -1, where + " 该被拒却开了界面");
                    test.assertTrue(f.said().equals(List.of(greeting)), where + " 没只说那一句拒绝的话 " + f.keys());
                    continue;
                }
                test.assertTrue(open.isPresent(), where + " 不该被拒");
                test.assertTrue(open.get().greeting().getContents() instanceof TranslatableContents said
                        && said.getKey().equals(greeting), where + " 界面上方的态度不对 " + open.get().greeting());
                long price = f.price(BUY, Items.BREAD);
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

    /** 蒙着脸进店：正派和中立的掌柜不开交易界面，做偏门生意的照做；开着界面时蒙上脸，报过的价作废、界面收起。 */
    @GameTest(maxTicks = 100)
    public void honestShopsTurnAwayACoveredFace(GameTestHelper test) {
        var real = ShopCounter.stranger;
        for (var kind : List.of(ShopFixture.UPRIGHT, ShopFixture.NEUTRAL, ShopFixture.CROOKED)) {
            try (var f = new ShopFixture(test, kind, 0)) {
                var customer = f.player;
                ShopCounter.stranger = player -> player == customer;
                boolean serves = kind.equals(ShopFixture.CROOKED);
                test.assertTrue(f.visit().isPresent() == serves, kind.getPath() + " 对蒙面客人的做法不对");
                test.assertTrue(f.keys().contains(MerchantsMod.KEY + "talk.covered") != serves,
                        kind.getPath() + " 说的话不对 " + f.keys());
            } finally {
                ShopCounter.stranger = real;
            }
        }
        try (var f = new ShopFixture(test, ShopFixture.UPRIGHT, 0)) {
            f.carry(ShopFixture.copper(BREAD));
            var quote = f.quote(BUY, Items.BREAD, 1);
            var customer = f.player;
            ShopCounter.stranger = player -> player == customer;
            try {
                f.confirm(quote);
                test.fail("蒙上脸还接着卖");
            } catch (TradeRejected stale) {
                test.assertTrue(stale.reason() == TradeRejected.Reason.STALE, "作废的缘由不对 " + stale.reason());
            }
            test.assertTrue(!f.trading() && f.carried(Items.BREAD) == 0, "蒙上脸以后界面还开着");
            test.assertTrue(f.keys().contains(MerchantsMod.KEY + "talk.covered"), "收了界面没说话 " + f.keys());
        } finally {
            ShopCounter.stranger = real;
        }
        for (var line : List.of("covered", "masked_robber", "masked_killer")) {
            test.assertTrue(Language.getInstance().has(MerchantsMod.KEY + "talk." + line), "缺 " + line);
        }
        test.succeed();
    }

    /** 蒙面做的事按缘由说：抢书卷、杀人各说各的；救人、还钱这类没有对得上的话，掌柜不开口。 */
    @GameTest(maxTicks = 100)
    public void aMaskedTaleIsToldForWhatItWas(GameTestHelper test) {
        test.assertTrue(ShopCounter.maskedLine("fallen.wrested").equals(Optional.of("masked_robber")), "夺卷说错了");
        for (var killed : List.of("peddler.killed", "friend.slain", "town_keeper.slain_keeper", "bequest.slain_disciple")) {
            test.assertTrue(ShopCounter.maskedLine(killed).equals(Optional.of("masked_killer")), "杀人说错了 " + killed);
        }
        for (var other : List.of("fallen.rescued", "fallen.escorted", "fallen.marked")) {
            test.assertTrue(ShopCounter.maskedLine(other).isEmpty(), "说成了杀人 " + other);
        }
        test.succeed();
    }

    /** 剧情里说得出口的每件真事，掌柜都有一句对得上的话。 */
    @GameTest(maxTicks = 100)
    public void everyTalkedDeedHasALine(GameTestHelper test) {
        for (var deed : RumorRules.DEEDS) {
            test.assertTrue(Language.getInstance().has(MerchantsMod.KEY + "talk." + deed), "掌柜没有话说 " + deed);
        }
        test.succeed();
    }

    /** 开着界面时品德掉到正派店不做的那一段：报过的价作废，界面收起，掌柜说那一句。 */
    @GameTest(maxTicks = 100)
    public void fallingIntoRuinMidTalkEndsTheTrade(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.UPRIGHT, 0)) {
            f.carry(ShopFixture.copper(BREAD));
            var quote = f.quote(BUY, Items.BREAD, 1);
            f.morality(-90);
            try {
                f.confirm(quote);
                test.fail("品德变坏以后照旧成交");
            } catch (TradeRejected stale) {
                test.assertTrue(stale.reason() == TradeRejected.Reason.STALE, "作废的缘由不对 " + stale.reason());
            }
            test.assertTrue(!f.trading() && f.carried(Items.BREAD) == 0, "品德变坏以后界面还开着");
            test.assertTrue(f.keys().contains(f.kind.key() + "greet.ruthless"), "收了界面没说话 " + f.keys());
        }
        test.succeed();
    }
}
