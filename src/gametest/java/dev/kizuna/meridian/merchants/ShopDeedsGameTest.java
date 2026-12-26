package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 当、赎、取定货各记一笔时间线；没办成的、平常买卖不记。 */
public final class ShopDeedsGameTest {
    private static final Identifier PAWNER = Identifier.parse("meridian_merchants_gametest:pawner");
    private static final Identifier SMITH = Identifier.parse("meridian_merchants_gametest:whetter");

    private static List<String> deeds(ShopFixture f) {
        return Timeline.deedsOf(f.level.getServer(), f.player.getUUID()).stream().map(deed -> deed.getType())
                .filter(type -> type.startsWith(MerchantsMod.MOD_ID + ":")).toList();
    }

    @GameTest(maxTicks = 100)
    public void pawningAndRedeemingAreRemembered(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry(new ItemStack(Items.IRON_SWORD));
            f.player.getInventory().setSelectedSlot(0);
            f.greet();
            f.press(ShopCounter.PAWN);
            test.assertTrue(deeds(f).isEmpty(), "只问了价也记");
            f.press(ShopCounter.PLEDGE);
            test.assertTrue(deeds(f).equals(List.of(ShopDeeds.PAWNED)), "当了没记对：" + deeds(f));
            var deed = Timeline.deedsOf(f.level.getServer(), f.player.getUUID()).getLast();
            test.assertTrue("minecraft:iron_sword".equals(deed.getDetailsMap().get(ShopDeeds.ITEM))
                    && PawnLedger.shop(f.settlement, f.kind.id()).equals(deed.getDetailsMap().get(ShopDeeds.SHOP)),
                    "记的物品或铺子不对：" + deed.getDetailsMap());
            f.player.getInventory().add(copper(64));
            f.greet();
            f.press(ShopCounter.REDEEM);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(deeds(f).equals(List.of(ShopDeeds.PAWNED, ShopDeeds.REDEEMED)), "赎了没记对：" + deeds(f));
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void collectingAnOrderIsRememberedButBuyingBreadIsNot(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            OrderLedger.get(f.level).take(PawnLedger.shop(f.settlement, f.kind.id()), f.player.getUUID(),
                    new ItemStack(Items.IRON_HELMET), 50, SmithOrders.now(f.level));
            f.carry(copper(10));
            f.greet();
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(deeds(f).isEmpty(), "尾款不够也记");
            f.carry(copper(150));
            f.greet();
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            f.press(ShopCounter.LOOK);
            f.press(ShopCounter.ASK);
            f.press(ShopCounter.PAY);
            test.assertTrue(f.carried(Items.BREAD) == 1 && deeds(f).equals(List.of(ShopDeeds.COLLECTED)),
                    "取货没记对，或买面包也记了：" + deeds(f));
        }
        test.succeed();
    }
}
