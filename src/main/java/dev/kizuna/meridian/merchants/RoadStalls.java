package dev.kizuna.meridian.merchants;

import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/** 不坐店的商人：认实体标签，交易界面和坐店的同一套。公开入口在 {@code api.TravellingStalls}。 */
public final class RoadStalls {
    static final String STALL = "meridian_merchants.stall";
    private static final String DAY_TAG = "meridian_merchants.stall_day=";

    private RoadStalls() { }

    public static boolean greet(ServerPlayer player, Mob seller, Identifier wares) {
        var kind = MerchantKinds.get(wares);
        if (kind.isEmpty()) {
            return false;
        }
        String today = DAY_TAG + TownShops.day(player.level());
        if (!seller.entityTags().contains(today)) {
            List.copyOf(seller.entityTags()).stream().filter(tag -> tag.startsWith(DAY_TAG)).forEach(seller::removeTag);
            seller.addTag(STALL);
            seller.addTag(TownShops.KIND_TAG + wares);
            seller.addTag(today);
            ShopGoods.restock(seller, kind.get(), TownShops.day(player.level()));
        }
        MerchantsMod.COUNTER.visit(player, seller);
        return trading(player, seller);
    }

    public static boolean trading(ServerPlayer player, Mob seller) {
        return MerchantsMod.COUNTER.talking(player, seller);
    }

    public static void close(ServerPlayer player, Mob seller) {
        if (trading(player, seller)) {
            MerchantsMod.COUNTER.leave(player, seller);
        }
    }

    static boolean is(Mob mob) {
        return mob.entityTags().contains(STALL);
    }
}
