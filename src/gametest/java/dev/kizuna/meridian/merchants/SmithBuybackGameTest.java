package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.SELL;

import dev.kizuna.meridian.currency.TradeRejected.Reason;
import dev.kizuna.meridian.inventory.MobInventories;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 驿站铁匠收兵器：自家卖的各档给卖价的四分之一，没挂卖价的旧兵器十二文；钱匣里的钱不够就不收。
 * 客人自己做得出的铁器和弓弩另给低价、一样一天三件，木石的不收：买料做了卖回来得亏。
 */
public final class SmithBuybackGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final int COMMON = 40;
    private static final int FORGED = 225;

    @GameTest
    public void plainArmsFetchTen(GameTestHelper test) {
        fetches(test, "meridian_story:white_wax_staff", 10);
    }

    /** 金斧由测试数据放进寻常那档：做不出、又不是低价标签里的铁器，照卖价四分之一。 */
    @GameTest
    public void commonArmsFetchForty(GameTestHelper test) {
        fetches(test, "minecraft:golden_axe", COMMON);
    }

    @GameTest
    public void homemadeIronFetchesLittle(GameTestHelper test) {
        for (var id : List.of("minecraft:iron_sword", "minecraft:iron_axe", "minecraft:iron_spear")) {
            fetches(test, id, 10);
        }
    }

    @GameTest
    public void homemadeBowsFetchLessThanTheirString(GameTestHelper test) {
        fetches(test, "minecraft:bow", 5);
        fetches(test, "minecraft:crossbow", 5);
    }

    /** 木石的摆在卖货那页，单价写「不收」，点了说一句，硬报价也报不出。 */
    @GameTest
    public void woodAndStoneAreTurnedAway(GameTestHelper test) {
        for (var id : List.of("minecraft:wooden_sword", "minecraft:wooden_axe", "minecraft:wooden_spear",
                "minecraft:stone_sword", "minecraft:stone_axe", "minecraft:stone_spear")) {
            try (var f = new ShopFixture(test, SMITH, 0)) {
                var goods = ShopFixture.item(id);
                f.carry(new ItemStack(goods));
                var told = f.told(goods);
                test.assertTrue(told.equals(Component.translatable(f.kind.key() + "refuse")), id + " 没说不收：" + told);
                test.assertTrue(f.refused(SELL, goods).reason() == Reason.GOODS && f.carried(goods) == 1, id + " 还收");
            }
        }
        test.succeed();
    }

    /** 一样一天三件，新的旧的合起来算；别的样照收，隔天再收。 */
    @GameTest
    public void threeOfAKindIsEnoughForOneDay(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            for (int sold = 0; sold < 3; sold++) {
                var bow = new ItemStack(Items.BOW);
                bow.setDamageValue(sold);
                f.carry(bow);
                f.sell(Items.BOW);
                test.assertTrue(f.carried(Items.BOW) == 0, "第 " + (sold + 1) + " 张弓没收");
            }
            f.carry(new ItemStack(Items.BOW), new ItemStack(Items.IRON_SWORD));
            var told = f.told(Items.BOW);
            test.assertTrue(told.equals(Component.translatable(f.kind.key() + "enough")), "第四张弓没说收够了：" + told);
            test.assertTrue(f.refused(SELL, Items.BOW).reason() == Reason.GOODS, "第四张弓还收");
            f.sell(Items.IRON_SWORD);
            test.assertTrue(f.carried(Items.IRON_SWORD) == 0, "弓收够了，剑也不收了");
            ShopGoods.restock(f.keeper, f.kind, TownShops.day(f.level));
            test.assertTrue(f.told(Items.BOW).getString().isEmpty(), "重新开张了还说收够了");
        }
        test.succeed();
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

    /** 一天的钱匣只够收四把金斧，第五把收不了；定打的开张时就收不了，有人花过钱才收得起。 */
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
            int axes = f.kind.till() / COMMON;
            for (int sold = 0; sold < axes; sold++) {
                f.carry(new ItemStack(Items.GOLDEN_AXE));
                f.sell(Items.GOLDEN_AXE);
            }
            f.carry(new ItemStack(Items.GOLDEN_AXE));
            test.assertTrue(f.refused(SELL, Items.GOLDEN_AXE).reason() == Reason.FUNDS, "第五把金斧，缘由不对");
            test.assertTrue(f.carried(Items.GOLDEN_AXE) == 1, "没收成却拿走了斧");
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
