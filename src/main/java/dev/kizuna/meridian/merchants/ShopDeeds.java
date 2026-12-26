package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/** 当东西、赎回、取走定打的货，各记一笔进时间线。平常买卖不记；定下一件见 {@link SmithDeeds}。 */
final class ShopDeeds {
    static final String PAWNED = MerchantsMod.MOD_ID + ":pawned";
    static final String REDEEMED = MerchantsMod.MOD_ID + ":redeemed";
    static final String COLLECTED = MerchantsMod.MOD_ID + ":order_collected";
    /** 附带的两栏：什么东西、哪家铺子。 */
    static final String ITEM = "item";
    static final String SHOP = "shop";

    private ShopDeeds() { }

    static void pawned(ServerPlayer player, Mob keeper, PawnLedger.Pledge pledge) {
        record(player, keeper, PAWNED, pledge.id(), pledge.shop(), pledge.goods());
    }

    static void redeemed(ServerPlayer player, Mob keeper, PawnLedger.Pledge pledge) {
        record(player, keeper, REDEEMED, pledge.id(), pledge.shop(), pledge.goods());
    }

    static void collected(ServerPlayer player, Mob keeper, SmithOrders.Placed order) {
        record(player, keeper, COLLECTED, order.id(), order.shop(), order.goods());
    }

    private static void record(ServerPlayer player, Mob keeper, String type, UUID id, String shop, ItemStack goods) {
        var level = player.level();
        var place = Timeline.place(level, keeper.blockPosition(), "");
        // 种类里的冒号换成斜杠，正好是「仓/行为」，再接这一笔的号。
        Timeline.record(level.getServer(), Report.of(type.replace(':', '/') + "/" + id, type, player.getStringUUID(),
                keeper.getStringUUID(), place)
                .with(Map.of(ITEM, BuiltInRegistries.ITEM.getKey(goods.getItem()).toString(), SHOP, shop)));
    }
}
