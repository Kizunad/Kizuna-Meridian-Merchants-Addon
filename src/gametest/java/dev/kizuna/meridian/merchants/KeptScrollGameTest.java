package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.BUY;

import dev.kizuna.meridian.human.server.HumanCultivation;
import dev.kizuna.meridian.story.fabric.MiddleJiaoGift;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;

/** 书铺给八脉全开、没读过中焦残卷的客人留一卷：按人算，别的客人看不见，买得到真东西；到手或读过就不再有。 */
public final class KeptScrollGameTest {
    private static final int TIMEOUT = 600;
    private static final Identifier BOOKSELLER = Identifier.parse("meridian_merchants:bookseller");
    private static final int PRICE = 800;

    private static void command(ShopFixture f, String text) {
        var server = f.level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "execute as " + f.player.getScoreboardName() + " run meridian " + text);
    }

    private static boolean embodied(ShopFixture f) {
        return TechniqueFabric.service().observe(f.player.getUUID()).isPresent();
    }

    private static void openEight(ShopFixture f) {
        HumanCultivation.MERIDIANS.forEach(meridian -> command(f, "opening complete " + meridian));
        f.test.assertTrue(MiddleJiaoGift.due(f.player), "八脉全开却不算差中焦残卷");
    }

    private static boolean listed(ShopFixture f) {
        return f.row(BUY, KeptScroll.stack().getItem()).isPresent();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void theBooksellerKeepsOneForWhoeverNeedsIt(GameTestHelper test) {
        var scroll = KeptScroll.stack().getItem();
        var reader = new ShopFixture(test, BOOKSELLER, 0);
        var other = new ShopFixture(test, BOOKSELLER, 0, test.absolutePos(new BlockPos(1, 1, 4)));
        test.startSequence().thenWaitUntil(() -> test.assertTrue(embodied(reader) && embodied(other), "等待身体"))
                .thenExecute(() -> {
                    test.assertFalse(listed(reader), "八脉没开的人也看见了中焦残卷");
                    openEight(reader);
                    reader.counter().leave(reader.player, reader.keeper);
                    var row = reader.row(BUY, scroll).orElseThrow(() -> new IllegalStateException("书铺没给他留中焦残卷"));
                    test.assertTrue(row.availableLots() == 1 && row.price().units()
                            == ShopCounter.judge(reader.player, reader.kind, reader.keeper).ask(PRICE), "份数或价钱不对：" + row);
                    // 同一位掌柜、同一时刻，换一个用不着的客人来看。
                    other.face(reader.keeper);
                    test.assertFalse(listed(other), "别的客人也看见了留给他的那一卷");
                    reader.carry(ShopFixture.copper(PRICE * 2));
                    reader.buy(scroll);
                    test.assertTrue(reader.carried(scroll) == 1 && reader.stocked(scroll) == 0, "付了钱没拿到残卷");
                    test.assertFalse(listed(reader), "残卷已经在身上，书铺还在卖");
                    // 没读就丢了，再来还有；读过以后没有。
                    reader.carry(ShopFixture.copper(PRICE * 2));
                    reader.counter().leave(reader.player, reader.keeper);
                    test.assertTrue(reader.row(BUY, scroll).filter(again -> again.availableLots() == 1).isPresent(),
                            "丢了再来，书铺没有了");
                    command(reader, "progression unlock");
                    test.assertFalse(listed(reader), "读过的人书铺还给他留着");
                    other.close();
                    reader.close();
                }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void otherShopsDoNotSellIt(GameTestHelper test) {
        var f = new ShopFixture(test, Identifier.parse("meridian_merchants:apothecary"), 0);
        test.startSequence().thenWaitUntil(() -> test.assertTrue(embodied(f), "等待身体")).thenExecute(() -> {
            openEight(f);
            test.assertFalse(listed(f), "药铺也卖中焦残卷");
            f.close();
        }).thenSucceed();
    }
}
