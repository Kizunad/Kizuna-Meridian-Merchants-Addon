package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.server.Report;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** 当东西、赎回、取走定打的货，各记一笔进时间线。平常买卖不记，只有卖掉 {@link #TALKED_ABOUT} 圈住的稀罕货
 * 记一笔，几日后有人说起；定下一件见 {@link SmithDeeds}。 */
final class ShopDeeds {
    static final String PAWNED = MerchantsMod.MOD_ID + ":pawned";
    static final String REDEEMED = MerchantsMod.MOD_ID + ":redeemed";
    static final String COLLECTED = MerchantsMod.MOD_ID + ":order_collected";
    static final String RARE_SOLD = MerchantsMod.MOD_ID + ":rare_sold";
    /** 卖给铺子会叫人说起的稀罕货。本仓留空，出这些东西的仓自己填。 */
    static final TagKey<Item> TALKED_ABOUT = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "talked_about"));
    /** 附带的两栏：什么东西、哪家铺子。 */
    static final String ITEM = "item";
    static final String SHOP = "shop";

    private ShopDeeds() { }

    static void pawned(ServerPlayer player, Mob keeper, PawnLedger.Pledge pledge) {
        record(player, keeper, PAWNED, pledge.id().toString(), pledge.shop(), pledge.goods());
    }

    static void redeemed(ServerPlayer player, Mob keeper, PawnLedger.Pledge pledge) {
        record(player, keeper, REDEEMED, pledge.id().toString(), pledge.shop(), pledge.goods());
    }

    static void collected(ServerPlayer player, Mob keeper, SmithOrders.Placed order) {
        record(player, keeper, COLLECTED, order.id().toString(), order.shop(), order.goods());
    }

    /** 同一天在同一家卖同一样，拆成几笔也只算一回。 */
    static void sold(ServerPlayer player, Mob keeper, MerchantKind kind, ItemStack goods) {
        var level = player.level();
        String shop = TownShops.get(level).shop(keeper.getUUID())
                .map(home -> PawnLedger.shop(home.settlement(), home.kind())).orElse(kind.id().toString());
        String id = String.join("/", player.getStringUUID(), Long.toString(TownShops.day(level)), shop,
                BuiltInRegistries.ITEM.getKey(goods.getItem()).toString());
        record(player, keeper, RARE_SOLD, id, shop, goods);
    }

    private static void record(ServerPlayer player, Mob keeper, String type, String id, String shop, ItemStack goods) {
        var level = player.level();
        var place = Timeline.place(level, keeper.blockPosition(), "");
        // 种类里的冒号换成斜杠，正好是「仓/行为」，再接这一笔的号。
        Timeline.record(level.getServer(), Report.of(type.replace(':', '/') + "/" + id, type, player.getStringUUID(),
                keeper.getStringUUID(), place)
                .with(Map.of(ITEM, BuiltInRegistries.ITEM.getKey(goods.getItem()).toString(), SHOP, shop)));
    }
}
