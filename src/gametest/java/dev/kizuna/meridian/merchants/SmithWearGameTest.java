package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.SELL;

import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeRejected.Reason;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 驿站铁匠收磨损过的兵器：按剩下的耐久折价，再破也给三成；过半的说一句为什么；收不起的指路去镇上。 */
public final class SmithWearGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final String KEY = "merchant.meridian_merchants.weaponsmith.";
    private static final int IRON = 10;
    private static final int COMMON = 40;

    @GameTest
    public void aSoundSwordFetchesFullPrice(GameTestHelper test) {
        sells(test, 0, IRON, Component.empty());
    }

    /** 正好一半还不算过半，只折价，不说话。 */
    @GameTest
    public void aHalfWornSwordFetchesHalf(GameTestHelper test) {
        sells(test, sword(0).getMaxDamage() / 2, IRON / 2, Component.empty());
    }

    @GameTest
    public void aSwordAboutToBreakStillFetchesThreeTenths(GameTestHelper test) {
        sells(test, sword(0).getMaxDamage() - 1, 3, Component.translatable(KEY + "worn.edged"));
    }

    private static void sells(GameTestHelper test, int damage, int price, Component words) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(sword(damage));
            test.assertTrue(f.price(SELL, Items.IRON_SWORD) == price,
                    "磨掉 " + damage + " 的铁剑收价是 " + f.price(SELL, Items.IRON_SWORD) + "，该是 " + price);
            var told = f.told(Items.IRON_SWORD);
            test.assertTrue(told.equals(words), "右栏那句话不对：" + told);
            f.sell(Items.IRON_SWORD);
            test.assertTrue(f.carried(Items.IRON_SWORD) == 0
                    && f.carried(ShopFixture.item("meridian_currency:copper_cash")) == price, "卖了以后钱货不对");
        }
        test.succeed();
    }

    /** 不会磨损的东西（废铁）不折价。 */
    @GameTest
    public void goodsWithoutWearKeepTheirPrice(GameTestHelper test) {
        var rules = MerchantKinds.get(SMITH).flatMap(MerchantKind::secondhand).orElseThrow();
        test.assertTrue(rules.worth(2, new ItemStack(Items.IRON_NUGGET)) == 2, "没有耐久的东西也折了价");
        test.succeed();
    }

    /** 各样东西用各样的话。 */
    @GameTest
    public void eachKindOfArmHasItsOwnExcuse(GameTestHelper test) {
        var rules = MerchantKinds.get(SMITH).flatMap(MerchantKind::secondhand).orElseThrow();
        java.util.Map.of(Items.WOODEN_SWORD, "wood", Items.BOW, "bow", Items.MACE, "blunt", Items.IRON_AXE, "edged",
                Items.FISHING_ROD, "plain").forEach((item, group) -> {
            var worn = new ItemStack(item);
            worn.setDamageValue(worn.getMaxDamage() - 1);
            test.assertTrue(rules.worn(worn).equals(java.util.Optional.of(group)), item + " 用错了话：" + rules.worn(worn));
        });
        test.succeed();
    }

    /** 整件比开张时的钱匣还贵，指他去镇上；磨旧了便宜到付得起，就收。 */
    @GameTest
    public void aBladeBeyondHisMeansIsSentToTown(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            f.carry(new ItemStack(Items.DIAMOND_SWORD));
            test.assertTrue(f.refused(SELL, Items.DIAMOND_SWORD).reason() == Reason.FUNDS, "收不起，缘由不对");
            var told = f.told(Items.DIAMOND_SWORD);
            test.assertTrue(told.equals(Component.translatable(KEY + "beyond")), "没指路：" + told);
        }
        try (var f = new ShopFixture(test, SMITH, 0)) {
            var worn = new ItemStack(Items.DIAMOND_SWORD);
            worn.setDamageValue(worn.getMaxDamage() / 2);
            f.carry(worn);
            f.sell(Items.DIAMOND_SWORD);
            test.assertTrue(f.carried(Items.DIAMOND_SWORD) == 0, "旧的付得起却没收");
        }
        test.succeed();
    }

    /** 只是今天的钱花完了，还用通用那句，不把人支去镇上。 */
    @GameTest
    public void aTillSpentForTheDaySendsNobodyAway(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            for (int left = f.kind.till(); left >= COMMON; left -= COMMON) {
                f.carry(new ItemStack(Items.GOLDEN_AXE));
                f.sell(Items.GOLDEN_AXE);
            }
            f.carry(new ItemStack(Items.GOLDEN_AXE));
            var told = f.told(Items.GOLDEN_AXE);
            test.assertTrue(told.equals(TradeCounter.label("till_funds")), "钱花完了说的话不对：" + told);
        }
        test.succeed();
    }

    private static ItemStack sword(int damage) {
        var sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(damage);
        return sword;
    }
}
