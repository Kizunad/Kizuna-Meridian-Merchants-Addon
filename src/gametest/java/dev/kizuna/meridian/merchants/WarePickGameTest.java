package dev.kizuna.meridian.merchants;

import java.util.HashSet;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** 货单项写了 {@code pick}：一个大标签每天只摆那么几样，挤不掉别的货；隔些日子每样都轮得到，同一天看几遍都一样。 */
public final class WarePickGameTest {
    private static final Identifier PICKY = Identifier.parse("meridian_merchants_gametest:picky");
    private static final int CROWD_PRICE = 5;
    private static final int CROWD = 12;
    private static final int PICK = 2;
    private static final int DAYS = 200;

    @GameTest
    public void aCrowdedTagTakesOnlyItsShareOfTheShelf(GameTestHelper test) {
        var kind = MerchantKinds.get(PICKY).orElseThrow();
        var merchant = new UUID(5, 11);
        var seen = new HashSet<Item>();
        for (long day = 0; day < DAYS; day++) {
            var lots = ShopGoods.today(kind, merchant, day);
            var crowd = lots.stream().filter(lot -> lot.price() == CROWD_PRICE).toList();
            test.assertTrue(crowd.size() == PICK, "第 " + day + " 天那个标签摆了 " + crowd.size() + " 样");
            test.assertTrue(lots.stream().anyMatch(lot -> lot.stack().is(Items.BREAD))
                    && lots.stream().anyMatch(lot -> lot.stack().is(Items.APPLE)), "第 " + day + " 天日用货被挤没了");
            var again = ShopGoods.today(kind, merchant, day);
            test.assertTrue(lots.stream().map(ShopGoods.Lot::index).toList()
                    .equals(again.stream().map(ShopGoods.Lot::index).toList()), "同一天两遍摆得不一样");
            crowd.forEach(lot -> seen.add(lot.stack().getItem()));
        }
        test.assertTrue(seen.size() == CROWD, DAYS + " 天只轮到 " + seen.size() + " 样");
        test.succeed();
    }
}
