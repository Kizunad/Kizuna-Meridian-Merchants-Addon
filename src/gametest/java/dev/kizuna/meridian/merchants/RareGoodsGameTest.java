package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.SELL;

import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.protocol.pb.TimelineMessages.Deed;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 贵货柜上付不出时指条路，便宜的不指；卖掉稀罕货记一笔时间线，平常买卖不记。 */
public final class RareGoodsGameTest {
    /** 钱匣 250 文；鹦鹉螺壳 100 文，算贵货、也是稀罕货；木板 60 文，都不算。 */
    private static final Identifier CURIO = Identifier.parse("meridian_merchants_gametest:curio");

    private static List<Deed> sales(ShopFixture f) {
        return Timeline.deedsOf(f.level.getServer(), f.player.getUUID()).stream()
                .filter(deed -> deed.getType().equals(ShopDeeds.RARE_SOLD)).toList();
    }

    @GameTest(maxTicks = 100)
    public void onlyDearGoodsAreSentElsewhereWhenTheTillRunsShort(GameTestHelper test) {
        try (var f = new ShopFixture(test, CURIO, 0)) {
            f.carry(new ItemStack(Items.NAUTILUS_SHELL, 3), new ItemStack(Items.OAK_PLANKS));
            test.assertTrue(f.told(Items.NAUTILUS_SHELL).equals(Component.empty()), "付得起也指了路");
            f.sell(Items.NAUTILUS_SHELL);
            f.sell(Items.NAUTILUS_SHELL);
            var dear = f.told(Items.NAUTILUS_SHELL);
            test.assertTrue(dear.equals(Component.translatable(f.kind.key() + "beyond")), "贵货付不出没指路：" + dear);
            var cheap = f.told(Items.OAK_PLANKS);
            test.assertTrue(cheap.equals(TradeCounter.label("till_funds")), "便宜货也指了路：" + cheap);
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void sellingARareThingIsRememberedOnceADay(GameTestHelper test) {
        try (var f = new ShopFixture(test, CURIO, 0)) {
            f.carry(new ItemStack(Items.NAUTILUS_SHELL, 2), new ItemStack(Items.OAK_PLANKS));
            f.told(Items.NAUTILUS_SHELL);
            test.assertTrue(sales(f).isEmpty(), "只问了价也记");
            f.sell(Items.NAUTILUS_SHELL);
            f.sell(Items.NAUTILUS_SHELL);
            var kept = sales(f);
            test.assertTrue(kept.size() == 1, "同一天卖两回同一样，记了 " + kept.size() + " 笔");
            var deed = kept.getFirst();
            test.assertTrue("minecraft:nautilus_shell".equals(deed.getDetailsMap().get(ShopDeeds.ITEM))
                    && PawnLedger.shop(f.settlement, f.kind.id()).equals(deed.getDetailsMap().get(ShopDeeds.SHOP))
                    && deed.getTarget().equals(f.keeper.getStringUUID()), "记的物品、铺子或掌柜不对：" + deed);
            var said = Timeline.saying(f.level.getServer(), deed);
            test.assertTrue(said.equals(java.util.Optional.of(
                    Component.translatable("timeline.meridian_merchants.deed.rare_sold",
                            Component.translatable(Items.NAUTILUS_SHELL.getDescriptionId())))), "说起来的话不对：" + said);
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void sellingOrdinaryGoodsIsNotRemembered(GameTestHelper test) {
        try (var f = new ShopFixture(test, CURIO, 0)) {
            f.carry(new ItemStack(Items.OAK_PLANKS));
            f.sell(Items.OAK_PLANKS);
            test.assertTrue(f.carried(Items.OAK_PLANKS) == 0 && sales(f).isEmpty(), "平常买卖也记了：" + sales(f));
        }
        test.succeed();
    }
}
