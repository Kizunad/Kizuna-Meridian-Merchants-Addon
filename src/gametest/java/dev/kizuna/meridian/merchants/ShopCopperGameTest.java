package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.currency.MerchantOffers.Page.BUY;
import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 贵的货拿一大把散铜钱付也买得成：掌柜背囊放不下时折成钱串、碎银入匣，两边合计一文不差。 */
public final class ShopCopperGameTest {
    private static final Identifier COSTLY = Identifier.parse("meridian_merchants_gametest:costly");
    private static final int BOOK = 800;
    private static final int BREAD = 1_800;

    @GameTest(maxTicks = 100)
    public void eightHundredInLooseCopperBuysTheBook(GameTestHelper test) {
        buy(test, BOOK, Items.BOOK, copper(BOOK));
        test.succeed();
    }

    /** 口袋只开十八格，纯散铜钱最多带 1152 文；最贵的 1800 文得搭一贯钱。 */
    @GameTest(maxTicks = 100)
    public void oneStringAndEightHundredCopperBuysTheDearestWare(GameTestHelper test) {
        buy(test, BREAD, Items.BREAD, new ItemStack(item("meridian_currency:cash_string"), 1), copper(800));
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void mixedSilverAndCopperBuysTheBook(GameTestHelper test) {
        buy(test, BOOK, Items.BOOK, new ItemStack(item("meridian_currency:silver_fragment"), 1), copper(700));
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void keeperBuriedInGoodsRefusesAndNothingMoves(GameTestHelper test) {
        try (var f = new ShopFixture(test, COSTLY, 0)) {
            f.carry(copper(BOOK));
            f.greet();
            var bag = MobInventories.open(f.keeper);
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                if (bag.peek(slot).isEmpty() || bag.peek(slot).is(item("meridian_currency:copper_cash"))) {
                    bag.exchange(slot, new ItemStack(Items.DIRT, 64));
                }
            }
            var rejected = f.refused(BUY, Items.BOOK);
            test.assertTrue(rejected.reason() == TradeRejected.Reason.SPACE && rejected.full() == TradeRejected.Full.PAYEE,
                    "掌柜背囊真满时没说是他放不下 " + rejected.reason() + "/" + rejected.full());
            test.assertTrue(money(f.player.getInventory()
                            .getNonEquipmentItems()) == BOOK && f.stocked(Items.BOOK) == 2 && f.carried(Items.BOOK) == 0,
                    "回绝以后钱货动了");
        }
        test.succeed();
    }

    private static void buy(GameTestHelper test, int price, Item goods, ItemStack... purse) {
        try (var f = new ShopFixture(test, COSTLY, 0)) {
            f.carry(purse);
            f.greet();
            long till = money(MobInventories.open(f.keeper).snapshot());
            test.assertTrue(f.price(BUY, goods) == price, "界面里的价不是 " + price);
            f.buy(goods);
            test.assertTrue(f.carried(goods) == 1 && f.stocked(goods) == 1, "货没交到手");
            long paid = money(f.player.getInventory().getNonEquipmentItems());
            long taken = money(MobInventories.open(f.keeper).snapshot());
            test.assertTrue(paid == 0 && taken == till + price, "总文数不对：客人剩 " + paid + "，钱匣 " + till + " → " + taken);
            // 散铜钱还留着，掌柜照样收得了东西。
            f.carry(new ItemStack(Items.WOOL.white()));
            f.sell(Items.WOOL.white());
            test.assertTrue(money(f.player.getInventory().getNonEquipmentItems()) > 0, "收了大钱以后付不出零钱");
        }
    }

    private static long money(List<ItemStack> stacks) {
        long total = 0;
        for (var stack : stacks) {
            var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            for (var coin : CurrencyMod.catalog().denominations()) {
                if (!stack.isEmpty() && coin.item().equals(id)) {
                    total += coin.value() * stack.getCount();
                }
            }
        }
        return total;
    }
}
