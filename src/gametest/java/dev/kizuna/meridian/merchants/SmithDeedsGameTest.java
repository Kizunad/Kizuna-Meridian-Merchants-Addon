package dev.kizuna.meridian.merchants;

import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.kizuna.meridian.merchants.api.SmithOrder;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;

/** 铸造仓登记给驿站铁匠的单：张张下得了、取得到；定打记进时间线，寻常的一单一笔，札甲、山文甲多记一笔没人知道的私造军甲。 */
public final class SmithDeedsGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants:weaponsmith");
    private static final String SHOP = "gametest@smith_deeds";

    @GameTest
    public void everyCommissionIsRemembered(GameTestHelper test) {
        var player = test.makeMockServerPlayerInLevel();
        var server = test.getLevel().getServer();
        try {
            var keeper = test.spawnWithNoFreeWill(EntityTypes.VILLAGER, new BlockPos(1, 1, 1));
            for (var name : new String[] {"dingda_sword", "zha_jia_shen", "shan_wen_kui"}) {
                int before = Timeline.deedsOf(server, player.getUUID()).size();
                var order = order(name);
                player.getInventory().clearContent();
                order.materials().forEach(used -> player.getInventory().add(new ItemStack(used.item(), used.count())));
                var placed = SmithOrders.place(player, SHOP, order, 1).orElseThrow();
                SmithOrders.COMMISSIONED.invoker().commissioned(player, keeper, order, placed);
                // 同一张单子再报一回，不多记。
                SmithOrders.COMMISSIONED.invoker().commissioned(player, keeper, order, placed);
                var deeds = Timeline.deedsOf(server, player.getUUID());
                boolean war = !name.equals("dingda_sword");
                test.assertTrue(deeds.size() == before + (war ? 2 : 1), name + " 记了 " + (deeds.size() - before) + " 笔");
                var plain = deeds.get(before);
                long days = Long.parseLong(plain.getDetailsOrThrow(SmithDeeds.READY))
                        - Long.parseLong(plain.getDetailsOrThrow(SmithDeeds.ORDERED));
                test.assertTrue(plain.getType().equals(SmithDeeds.COMMISSIONED) && plain.getKnown()
                        && plain.getDetailsOrThrow(ShopDeeds.ITEM).equals(BuiltInRegistries.ITEM.getKey(order.result().getItem()).toString())
                        && plain.getDetailsOrThrow(ShopDeeds.SHOP).equals(SHOP) && days == order.days(), name + " 记得不对：" + plain);
                if (war) {
                    var secret = deeds.get(before + 1);
                    test.assertTrue(secret.getType().equals(SmithDeeds.WAR_ARMOUR) && !secret.getKnown()
                            && secret.getWitnessesList().equals(List.of(keeper.getStringUUID())), name + " 私造军甲记得不对：" + secret);
                }
            }
        } finally {
            server.getPlayerList().remove(player);
        }
        test.succeed();
    }

    /** 登记写坏的单会被跳过、只记日志，所以先拿文件数对一遍，再一张张下单、取货。 */
    @GameTest
    public void everyRegisteredOrderCanBePlacedAndFetched(GameTestHelper test) {
        var level = test.getLevel();
        var orders = SmithOrders.at(SMITH);
        var written = written(test);
        test.assertTrue(!written.isEmpty() && orders.stream().map(SmithOrder::id).collect(Collectors.toSet()).equals(written),
                "登记了 " + written + "，读进来的只有 " + orders.stream().map(SmithOrder::id).toList());
        test.assertTrue(written.stream().anyMatch(id -> id.getNamespace().equals("meridian_forge")), "铸造仓一张单都没登记");
        var player = test.makeMockServerPlayerInLevel();
        try {
            for (var order : orders) {
                String shop = "gametest@" + order.id();
                player.getInventory().clearContent();
                test.assertTrue(SmithOrders.place(player, shop, order, 1).isEmpty(), order.id() + " 没料也接");
                order.materials().forEach(used -> player.getInventory().add(new ItemStack(used.item(), used.count())));
                var placed = SmithOrders.place(player, shop, order, 1).orElseThrow();
                test.assertTrue(order.materials().stream().allMatch(used -> player.getInventory().countItem(used.item()) == 0),
                        order.id() + " 没收齐料");
                test.assertTrue(!SmithOrders.fetch(player, placed.id()), order.id() + " 当天就能取");
                // 时辰没法快进：换成一张今天到日子的单子再取。
                var ledger = OrderLedger.get(level);
                ledger.close(placed.id());
                var due = ledger.take(shop, player.getUUID(), placed.goods(), 1, SmithOrders.now(level));
                test.assertTrue(SmithOrders.fetch(player, due.id())
                        && player.getInventory().countItem(order.result().getItem()) == 1
                        && SmithOrders.owned(player, shop).isEmpty(), order.id() + " 取不到");
            }
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static Set<Identifier> written(GameTestHelper test) {
        var found = new HashSet<Identifier>();
        test.getLevel().getServer().getResourceManager().listResources("smith_order",
                path -> path.getPath().endsWith(".json")).forEach((file, resource) -> {
            try (var reader = resource.openAsReader()) {
                if (JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("smiths")
                        .contains(new JsonPrimitive(SMITH.toString()))) {
                    String name = file.getPath();
                    found.add(Identifier.fromNamespaceAndPath(file.getNamespace(),
                            name.substring(name.indexOf('/') + 1, name.length() - ".json".length())));
                }
            } catch (IOException broken) {
                throw new UncheckedIOException(broken);
            }
        });
        return found;
    }

    private static SmithOrder order(String name) {
        return SmithOrders.at(SMITH).stream().filter(order -> order.id().equals(
                Identifier.fromNamespaceAndPath("meridian_forge", name))).findFirst().orElseThrow();
    }
}
