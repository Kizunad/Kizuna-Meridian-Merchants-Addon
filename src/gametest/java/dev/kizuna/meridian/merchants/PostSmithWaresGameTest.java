package dev.kizuna.meridian.merchants;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** 驿站铁匠卖镖师、皮甲两套和铁臂甲、麻布衬：每件都在正式货单上、价钱对，隔些日子轮得到，真买得走。 */
public final class PostSmithWaresGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final Map<String, Integer> ARMOUR = Map.of("biao_mao", 25, "biao_hao_kan", 60, "biao_hu_wan", 35,
            "biao_bang_tui", 40, "pi_jia_kui", 40, "pi_jia_shen", 90, "pi_jia_bi", 50, "pi_jia_tui", 60,
            "tie_bi_jia", 150, "feng_tie_ma_bu_chen", 180);
    /** 别的仓往里填货的几档：测试数据各放一件原版的进去，看价和件数。 */
    private static final Map<Item, Integer> TIERS = Map.of(Items.DIAMOND_SWORD, 900, Items.FISHING_ROD, 700,
            Items.SHIELD, 90, Items.ARROW, 25);
    private static final int PACK = 12;
    private static final int PACKS = 2;
    private static final int DAILY = 10;
    private static final int DAYS = 200;
    private static final int SHOPS = 80;
    private static final int PURSE = 200;

    @GameTest(maxTicks = 100)
    public void armourTurnsUpAndSells(GameTestHelper test) {
        var kind = MerchantKinds.get(SMITH).orElseThrow();
        test.assertTrue(kind.daily() == DAILY, "每天摆 " + kind.daily() + " 样");
        Set<String> seen = new HashSet<>();
        var merchant = new UUID(3, 7);
        for (long day = 0; day < DAYS; day++) {
            for (var lot : ShopGoods.today(kind, merchant, day)) {
                var id = BuiltInRegistries.ITEM.getKey(lot.stack().getItem());
                if (id.getNamespace().equals("bs3d_gear") && ARMOUR.containsKey(id.getPath())) {
                    test.assertTrue(lot.price() == ARMOUR.get(id.getPath()) && lot.stack().getCount() == 1,
                            id + " 的价或件数不对");
                    seen.add(id.getPath());
                }
            }
        }
        test.assertTrue(seen.equals(ARMOUR.keySet()), "有几件从没摆出来，见到的只有 " + seen);
        // 一家一家问过去，摆着甲的就买下来，直到每件都真买到手。
        Set<String> bought = new HashSet<>();
        for (int shop = 0; shop < SHOPS && bought.size() < ARMOUR.size(); shop++) {
            try (var f = new ShopFixture(test, SMITH, 0)) {
                for (var listed : ShopGoods.listed(f.keeper, f.kind, TownShops.day(f.level))) {
                    var id = BuiltInRegistries.ITEM.getKey(listed.lot().stack().getItem());
                    if (id.getNamespace().equals("bs3d_gear") && ARMOUR.containsKey(id.getPath())
                            && !bought.contains(id.getPath())) {
                        buy(f, listed.lot());
                        test.assertTrue(f.carried(listed.lot().stack().getItem()) == 1
                                && f.carried(BuiltInRegistries.ITEM.getValue(ShopGoods.COPPER_CASH))
                                == PURSE - listed.lot().price(), id + " 没买成");
                        bought.add(id.getPath());
                    }
                }
            }
        }
        test.assertTrue(bought.equals(ARMOUR.keySet()), "只买到 " + bought);
        test.succeed();
    }

    @GameTest
    public void otherAddonsStockEachTierAtItsPrice(GameTestHelper test) {
        var kind = MerchantKinds.get(SMITH).orElseThrow();
        test.assertTrue(kind.smith().isEmpty(), "铁匠干活的动作还没进来，先不接磨刀");
        TIERS.forEach((item, price) -> {
            var ware = kind.wares().stream().filter(entry -> entry.price() == price && entry.expand().stream()
                    .anyMatch(stack -> stack.is(item))).findFirst();
            test.assertTrue(ware.isPresent(), item + " 没按 " + price + " 文上架");
            test.assertTrue(ware.orElseThrow().pack() == (item == Items.ARROW ? PACK : 1), item + " 一份的件数不对");
            int count = ware.orElseThrow().expand().stream().filter(stack -> stack.is(item)).findFirst().orElseThrow().getCount();
            test.assertTrue(count == (item == Items.ARROW ? PACK * PACKS : 1), item + " 一天摆 " + count + " 件");
        });
        test.succeed();
    }

    /** 短箭按包卖：付一份的钱拿一包，两包卖完就没了。 */
    @GameTest(maxTicks = 100)
    public void boltsSellByThePack(GameTestHelper test) {
        for (int shop = 0; shop < SHOPS; shop++) {
            try (var f = new ShopFixture(test, SMITH, 0)) {
                var listed = arrows(f);
                if (listed.isEmpty()) {
                    continue;
                }
                test.assertTrue(listed.get().left() == PACKS, "摆出 " + listed.get().left() + " 包");
                var cash = BuiltInRegistries.ITEM.getValue(ShopGoods.COPPER_CASH);
                for (int left = PACKS - 1; left >= 0; left--) {
                    buy(f, listed.get().lot());
                    int now = arrows(f).orElseThrow().left();
                    test.assertTrue(f.carried(Items.ARROW) == PACK && f.carried(cash) == PURSE - listed.get().lot().price()
                            && now == left, "一包拿到 " + f.carried(Items.ARROW) + " 支，还剩 " + now + " 包");
                }
                test.succeed();
                return;
            }
        }
        test.fail("问了 " + SHOPS + " 家都没摆箭");
    }

    private static Optional<ShopGoods.Listed> arrows(ShopFixture f) {
        return ShopGoods.listed(f.keeper, f.kind, TownShops.day(f.level)).stream()
                .filter(listed -> listed.lot().stack().is(Items.ARROW)).findFirst();
    }

    private static void buy(ShopFixture f, ShopGoods.Lot wanted) {
        f.carry(ShopFixture.copper(PURSE));
        f.greet();
        f.press(ShopCounter.LOOK);
        for (int i = 0; i < DAILY && f.counter().lot(f.player.getUUID()) != wanted.index(); i++) {
            f.press(ShopCounter.NEXT);
        }
        f.press(ShopCounter.ASK);
        f.press(ShopCounter.PAY);
    }
}
