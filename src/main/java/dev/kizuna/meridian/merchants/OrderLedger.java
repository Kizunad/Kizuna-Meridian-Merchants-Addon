package dev.kizuna.meridian.merchants;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.merchants.api.SmithOrders.Placed;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** 铁匠铺的定单账：记在铺子名下，换了掌柜照认；不过期，一直替客人留着。 */
public final class OrderLedger extends SavedData {
    public static final long DAY = TownShops.DAY;
    private static final Codec<Placed> ORDER = RecordCodecBuilder.create(b -> b.group(
            UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(Placed::id),
            Codec.STRING.fieldOf("shop").forGetter(Placed::shop),
            UUIDUtil.STRING_CODEC.fieldOf("owner").forGetter(Placed::owner),
            ItemStack.CODEC.fieldOf("goods").forGetter(Placed::goods),
            Codec.LONG.fieldOf("balance").forGetter(Placed::balance),
            Codec.LONG.fieldOf("ready").forGetter(Placed::ready)).apply(b, Placed::new));
    static final Codec<OrderLedger> CODEC = KeptEntries.codec(ORDER)
            .xmap(OrderLedger::new, ledger -> KeptEntries.join(ledger.orders.values(), ledger.unread));
    static final SavedDataType<OrderLedger> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_merchants:smith_orders_v1"), () -> new OrderLedger(List.of()), CODEC, null);

    private final Map<UUID, Placed> orders = new HashMap<>();
    /** 读不出的几条，原样留着。 */
    private final List<Dynamic<?>> unread;

    private OrderLedger(List<Either<Placed, Dynamic<?>>> saved) {
        unread = KeptEntries.split("铁匠铺定单账", saved, order -> orders.put(order.id(), order));
    }

    public static OrderLedger get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public Placed take(String shop, UUID owner, ItemStack goods, long balance, long ready) {
        var order = new Placed(UUID.randomUUID(), shop, owner, goods.copy(), balance, ready);
        orders.put(order.id(), order);
        setDirty();
        return order;
    }

    public Optional<Placed> find(UUID id) {
        return Optional.ofNullable(orders.get(id));
    }

    /** 他在这家的，先好的在前。 */
    public List<Placed> owned(String shop, UUID owner) {
        return orders.values().stream().filter(order -> order.shop().equals(shop) && order.owner().equals(owner))
                .sorted(Comparator.comparingLong(Placed::ready).thenComparing(Placed::id)).toList();
    }

    public void close(UUID id) {
        orders.remove(id);
        setDirty();
    }
}
