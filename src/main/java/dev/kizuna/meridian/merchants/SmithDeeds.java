package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.merchants.api.SmithOrder;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;

/**
 * 定打记进时间线：每张单子一笔；定的是军中制式的甲，另记一笔私造军甲，留给捕快和官府以后读。
 * 哪些算军甲由铸造仓的标签写，这里只认标签 ID。事迹类型沿用铸造仓的命名空间，存档里认得出。
 */
final class SmithDeeds {
    private static final String FORGE = "meridian_forge";
    static final String COMMISSIONED = FORGE + ":smith_commissioned";
    static final String WAR_ARMOUR = FORGE + ":war_armour_commissioned";
    /** 物品、铺子之外再附两栏：哪天下单、哪天能取（主世界第几日）。 */
    static final String ORDERED = "ordered_day";
    static final String READY = "ready_day";
    static final TagKey<Item> ARMY_PATTERN = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(FORGE, "war_armour"));

    private SmithDeeds() { }

    static void initialize() {
        SmithOrders.COMMISSIONED.register(SmithDeeds::commissioned);
    }

    private static void commissioned(ServerPlayer player, Mob keeper, SmithOrder order, SmithOrders.Placed placed) {
        var level = player.level();
        var server = level.getServer();
        var place = Timeline.place(level, keeper.blockPosition(), "");
        var details = Map.of(ShopDeeds.ITEM, BuiltInRegistries.ITEM.getKey(order.result().getItem()).toString(),
                ShopDeeds.SHOP, placed.shop(), ORDERED, day(SmithOrders.now(level)), READY, day(placed.ready()));
        String key = FORGE + "/order/" + placed.id();
        Timeline.record(server, Report.of(key + "/commissioned", COMMISSIONED, player.getStringUUID(),
                keeper.getStringUUID(), place).with(details));
        if (order.result().is(ARMY_PATTERN)) {
            // 官府还不知道，见过的只有接这活的铁匠。
            Timeline.record(server, Report.of(key + "/war_armour", WAR_ARMOUR, player.getStringUUID(),
                    keeper.getStringUUID(), place).with(details).seenBy(List.of(keeper.getStringUUID())).unseen());
        }
    }

    private static String day(long time) {
        return Long.toString(Math.floorDiv(time, OrderLedger.DAY));
    }
}
