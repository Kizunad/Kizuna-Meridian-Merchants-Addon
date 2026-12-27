package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.SELL;

import dev.kizuna.meridian.currency.TradeRejected.Reason;
import dev.kizuna.meridian.inventory.MobInventories;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 驿站铁匠收兵器：自家卖的各档给卖价的四分之一，没挂卖价的旧兵器十二文；钱匣里的钱不够就不收。 */
public final class SmithBuybackGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final int IRON = 40;
    private static final int FORGED = 225;

    @GameTest
    public void plainArmsFetchTen(GameTestHelper test) {
        fetches(test, "minecraft:wooden_sword", 10);
    }

    @GameTest
    public void stoneFetchesPlainMoneyThoughItIsAlsoAnOldWeapon(GameTestHelper test) {
        fetches(test, "minecraft:stone_sword", 10);
    }

    @GameTest
    public void ironFetchesForty(GameTestHelper test) {
        fetches(test, "minecraft:iron_sword", IRON);
    }

    @GameTest
    public void fineArmsFetchAHundredAndFifty(GameTestHelper test) {
        fetches(test, "meridian_story:broad_tipped_steel_saber", 150);
    }

    @GameTest
    public void lightForgedArmsFetchAHundredAndSeventyFive(GameTestHelper test) {
        fetches(test, "minecraft:fishing_rod", 175);
    }

    @GameTest
    public void forgedArmsFetchTwoHundredAndTwentyFive(GameTestHelper test) {
        fetches(test, "minecraft:diamond_sword", FORGED);
    }

    @GameTest
    public void superiorArmsFetchFourHundredAndFifty(GameTestHelper test) {
        fetches(test, "minecraft:netherite_sword", 450);
    }

    /** 金剑不在货单上，只在旧兵器标签里（测试数据放进去的）。 */
    @GameTest
    public void anOldWeaponHeDoesNotStockFetchesTwelve(GameTestHelper test) {
        fetches(test, "minecraft:golden_sword", 12);
    }

    private static void fetches(GameTestHelper test, String id, int price) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            var goods = ShopFixture.item(id);
            f.carry(new ItemStack(goods));
            // 上品和定打比一天的钱匣还贵，先垫够钱。
            fill(f, price);
            test.assertTrue(f.price(SELL, goods) == price, id + " 收价是 " + f.price(SELL, goods) + "，该是 " + price);
            f.sell(goods);
            test.assertTrue(f.carried(goods) == 0 && f.carried(ShopFixture.item("meridian_currency:copper_cash")) == price,
                    id + " 卖了以后钱货不对");
        }
        test.succeed();
    }

    /** 一天的钱匣只够收四把铁剑，第五把收不了；定打的开张时就收不了，有人花过钱才收得起。 */
    @GameTest
    public void anEmptyTillTurnsArmsAway(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(new ItemStack(Items.DIAMOND_SWORD));
            test.assertTrue(f.refused(SELL, Items.DIAMOND_SWORD).reason() == Reason.FUNDS, "钱匣付不起定打的，缘由不对");
            fill(f, FORGED);
            f.sell(Items.DIAMOND_SWORD);
            test.assertTrue(f.carried(Items.DIAMOND_SWORD) == 0, "钱够了还没收");
        }
        try (var f = new ShopFixture(test, SMITH, 0)) {
            int swords = f.kind.till() / IRON;
            for (int sold = 0; sold < swords; sold++) {
                f.carry(new ItemStack(Items.IRON_SWORD));
                f.sell(Items.IRON_SWORD);
            }
            f.carry(new ItemStack(Items.IRON_SWORD));
            test.assertTrue(f.refused(SELL, Items.IRON_SWORD).reason() == Reason.FUNDS, "第五把铁剑，缘由不对");
            test.assertTrue(f.carried(Items.IRON_SWORD) == 1, "没收成却拿走了剑");
        }
        test.succeed();
    }

    private static void fill(ShopFixture f, int price) {
        var cash = ShopFixture.item("meridian_currency:copper_cash");
        // 开张会清空背囊重摆，先开过窗再垫。
        f.view();
        for (int missing = price - f.stocked(cash); missing > 0; missing -= cash.getDefaultMaxStackSize()) {
            MobInventories.open(f.keeper).insert(ShopFixture.copper(Math.min(missing, cash.getDefaultMaxStackSize())));
        }
    }
}
