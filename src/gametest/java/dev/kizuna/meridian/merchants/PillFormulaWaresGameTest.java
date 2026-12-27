package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.brewing.fabric.alchemy.PillRecipes;
import dev.kizuna.meridian.brewing.server.alchemy.PillSource;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 药铺卖的丹方和图鉴里来路写着药铺的是同一批；一天摆两张，隔些日子每张都轮得到。 */
public final class PillFormulaWaresGameTest {
    private static final Identifier APOTHECARY = Identifier.parse("meridian_merchants:apothecary");
    private static final Identifier SCROLL = Identifier.parse("meridian_brewing:pill_scroll");
    private static final Identifier RECIPE = Identifier.parse("meridian_brewing:pill_recipe");
    private static final int A_DAY = 2;
    private static final int DAYS = 200;

    @GameTest
    public void theApothecarySellsExactlyTheFormulasTheGuideSends(GameTestHelper test) {
        var expected = new TreeSet<String>();
        PillRecipes.all(test.getLevel().getServer()).forEach((id, recipe) -> {
            if (recipe.sources().contains(PillSource.APOTHECARY)) {
                expected.add(id);
            }
        });
        var kind = MerchantKinds.get(APOTHECARY).orElseThrow();
        var listed = new TreeSet<>(formulas(kind.wares().stream().flatMap(ware -> ware.expand().stream()).toList()));
        test.assertTrue(!expected.isEmpty() && listed.equals(expected), "药铺该卖 " + expected + "，货单上是 " + listed);

        Set<String> seen = new HashSet<>();
        var merchant = new UUID(3, 17);
        for (long day = 0; day < DAYS; day++) {
            var today = formulas(ShopGoods.today(kind, merchant, day).stream().map(ShopGoods.Lot::stack).toList());
            test.assertTrue(today.size() <= A_DAY, "第 " + day + " 天摆了 " + today);
            seen.addAll(today);
        }
        test.assertTrue(seen.equals(expected), DAYS + " 天只轮到 " + seen);
        test.succeed();
    }

    @SuppressWarnings("unchecked")
    private static List<String> formulas(List<ItemStack> stacks) {
        Item scroll = BuiltInRegistries.ITEM.getValue(SCROLL);
        var recipe = (DataComponentType<String>) BuiltInRegistries.DATA_COMPONENT_TYPE.getValue(RECIPE);
        return stacks.stream().filter(stack -> stack.is(scroll)).map(stack -> stack.get(recipe)).toList();
    }
}
