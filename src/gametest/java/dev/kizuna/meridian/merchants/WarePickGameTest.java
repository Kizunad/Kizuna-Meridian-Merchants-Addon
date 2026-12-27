package dev.kizuna.meridian.merchants;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** 货单项写了 {@code pick}：一个大标签每天只摆那么几样，挤不掉别的货；隔些日子每样都轮得到，同一天看几遍都一样。写了份额的货架每天都守份额。 */
public final class WarePickGameTest {
    private static final Identifier PICKY = Identifier.parse("meridian_merchants_gametest:picky");
    private static final Identifier SHARED_SHELF = Identifier.parse("meridian_merchants_gametest:shared_shelf");
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final Set<String> GOOD = Set.of("fine", "forged_light", "forged", "superior");
    private static final int MOST_PLAIN = 2;
    private static final int LEAST_IRON = 6;
    private static final List<UUID> SMITHS = List.of(new UUID(3, 7), new UUID(5, 11), new UUID(8, 13));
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

    /** 驿站铁匠：每天木石兵器至多两样，铁器以上至少六样，好兵器至少一样，架子总是满的；不分档的护具、箭、书照样轮得到。 */
    @GameTest
    public void theSmithNeverFillsHisRackWithWoodAndStone(GameTestHelper test) {
        var kind = MerchantKinds.get(SMITH).orElseThrow();
        for (var merchant : SMITHS) {
            var untiered = new HashSet<Item>();
            for (long day = 0; day < DAYS; day++) {
                var lots = ShopGoods.today(kind, merchant, day);
                long plain = lots.stream().filter(lot -> lot.tier().equals("plain")).count();
                long good = lots.stream().filter(lot -> GOOD.contains(lot.tier())).count();
                long iron = good + lots.stream().filter(lot -> lot.tier().equals("common")).count();
                test.assertTrue(lots.size() == kind.daily() && plain <= MOST_PLAIN && iron >= LEAST_IRON && good >= 1,
                        "第 " + day + " 天摆了 " + lots.size() + " 样：木石 " + plain + "，铁器以上 " + iron + "，好兵器 " + good);
                lots.stream().filter(lot -> lot.tier().isEmpty()).forEach(lot -> untiered.add(lot.stack().getItem()));
            }
            long all = kind.wares().stream().filter(ware -> ware.tier().isEmpty()).mapToLong(ware -> ware.expand().size()).sum();
            test.assertTrue(untiered.size() == all, "不分档的 " + all + " 样只轮到 " + untiered.size() + " 样");
        }
        test.succeed();
    }

    /** 要三样的那档只有一样货，限两样的那档货多：缺的位子由多的补满，不留空位。 */
    @GameTest
    public void aShortTierYieldsItsPlaces(GameTestHelper test) {
        var kind = MerchantKinds.get(SHARED_SHELF).orElseThrow();
        for (long day = 0; day < DAYS; day++) {
            var lots = ShopGoods.today(kind, SMITHS.getFirst(), day);
            test.assertTrue(lots.size() == kind.daily() && lots.stream().map(ShopGoods.Lot::index).distinct().count() == lots.size(),
                    "第 " + day + " 天摆了 " + lots.size() + " 样，或者摆重了");
            test.assertTrue(lots.stream().anyMatch(lot -> lot.stack().is(Items.APPLE))
                    && lots.stream().anyMatch(lot -> lot.stack().is(Items.BREAD)), "第 " + day + " 天该摆的没摆");
        }
        test.succeed();
    }
}
