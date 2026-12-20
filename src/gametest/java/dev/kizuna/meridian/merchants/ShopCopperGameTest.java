package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import dev.kizuna.meridian.currency.CurrencyMod;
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
        buy(test, false, BOOK, Items.BOOK, copper(BOOK));
        test.succeed();
    }

    /** 口袋只开十八格，纯散铜钱最多带 1152 文；最贵的 1800 文得搭一贯钱。 */
    @GameTest(maxTicks = 100)
    public void oneStringAndEightHundredCopperBuysTheDearestWare(GameTestHelper test) {
        buy(test, true, BREAD, Items.BREAD, new ItemStack(item("meridian_currency:cash_string"), 1), copper(800));
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void mixedSilverAndCopperBuysTheBook(GameTestHelper test) {
        buy(test, false, BOOK, Items.BOOK, new ItemStack(item("meridian_currency:silver_fragment"), 1), copper(700));
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void keeperBuriedInGoodsRefusesWithALineAndNothingMoves(GameTestHelper test) {
        try (var f = new ShopFixture(test, COSTLY, 0)) {
            f.carry(copper(BOOK));
            f.greet();
            var bag = MobInventories.open(f.keeper);
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                if (bag.peek(slot).isEmpty() || bag.peek(slot).is(item("meridian_currency:copper_cash"))) {
                    bag.exchange(slot, new ItemStack(Items.DIRT, 64));
                }
            }
            f.press(ShopCounter.LOOK);
            f.press(ShopCounter.ASK);
            f.press(ShopCounter.PAY);
            test.assertTrue(f.keys().contains(f.kind.key() + "full") && !f.keys().contains(f.kind.key() + "cannot"),
                    "掌柜背囊真满时没说自己放不下 " + f.keys());
            test.assertTrue(!f.keys().contains(f.kind.key() + "sold") && money(f.player.getInventory()
                            .getNonEquipmentItems()) == BOOK && f.stocked(Items.BOOK) == 2 && f.carried(Items.BOOK) == 0,
                    "回绝以后钱货动了");
        }
        test.succeed();
    }

    private static void buy(GameTestHelper test, boolean second, int price, Item goods, ItemStack... purse) {
        try (var f = new ShopFixture(test, COSTLY, 0)) {
            f.carry(purse);
            f.greet();
            long till = money(MobInventories.open(f.keeper).snapshot());
            f.press(ShopCounter.LOOK);
            if (second) {
                f.press(ShopCounter.NEXT);
            }
            f.press(ShopCounter.ASK);
            test.assertTrue(f.counter().price(f.player.getUUID()) == price, "问到的价不是 " + price);
            f.press(ShopCounter.PAY);
            test.assertTrue(f.keys().contains(f.kind.key() + "sold"), price + " 文没成交 " + f.keys());
            test.assertTrue(f.carried(goods) == 1 && f.stocked(goods) == 1, "货没交到手");
            long paid = money(f.player.getInventory().getNonEquipmentItems());
            long taken = money(MobInventories.open(f.keeper).snapshot());
            test.assertTrue(paid == 0 && taken == till + price, "总文数不对：客人剩 " + paid + "，钱匣 " + till + " → " + taken);
            // 散铜钱还留着，掌柜照样收得了东西。
            f.carry(new ItemStack(Items.WOOL.white()));
            f.greet();
            f.press(ShopCounter.SELL);
            f.press(ShopCounter.HAND);
            test.assertTrue(f.keys().contains(f.kind.key() + "bought"), "收了大钱以后付不出零钱 " + f.keys());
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
