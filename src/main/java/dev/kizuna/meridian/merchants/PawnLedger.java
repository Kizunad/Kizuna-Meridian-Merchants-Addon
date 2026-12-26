package dev.kizuna.meridian.merchants;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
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

/**
 * 当铺的账：当掉的原物连同附魔、耐久、里头装的东西一起存在这里，不放在掌柜身上。账记在铺子名下，
 * 掌柜死了换人，接手的照样认。到期没赎的归铺子，从账上划掉。
 */
final class PawnLedger extends SavedData {
    /**
     * 当着的一件。
     *
     * @param shop 哪家铺子，见 {@link #shop}
     * @param owner 谁来当的
     * @param loan 当时给了几文
     * @param due 过了主世界的这一刻就归铺子
     */
    record Pledge(UUID id, String shop, UUID owner, ItemStack goods, long loan, long due) {
        private static final Codec<Pledge> CODEC = RecordCodecBuilder.create(b -> b.group(
                UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(Pledge::id),
                Codec.STRING.fieldOf("shop").forGetter(Pledge::shop),
                UUIDUtil.STRING_CODEC.fieldOf("owner").forGetter(Pledge::owner),
                ItemStack.CODEC.fieldOf("goods").forGetter(Pledge::goods),
                Codec.LONG.fieldOf("loan").forGetter(Pledge::loan),
                Codec.LONG.fieldOf("due").forGetter(Pledge::due)).apply(b, Pledge::new));
    }

    static final Codec<PawnLedger> CODEC = RecordCodecBuilder.create(b -> b.group(
            KeptEntries.codec(Pledge.CODEC).fieldOf("pledges")
                    .forGetter(ledger -> KeptEntries.join(ledger.pledges.values(), ledger.unread)),
            Codec.unboundedMap(Codec.STRING, Codec.INT).fieldOf("visits").forGetter(ledger -> Map.copyOf(ledger.visits)))
            .apply(b, PawnLedger::new));
    static final SavedDataType<PawnLedger> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_merchants:pawns_v1"), () -> new PawnLedger(List.of(), Map.of()), CODEC, null);

    private final Map<UUID, Pledge> pledges = new HashMap<>();
    /** 读不出的几条，原样留着。 */
    private final List<Dynamic<?>> unread;
    /** 「铺子|玩家」当过几次；熟客看这个。 */
    private final Map<String, Integer> visits;

    private PawnLedger(List<Either<Pledge, Dynamic<?>>> saved, Map<String, Integer> visits) {
        unread = KeptEntries.split("当铺的账", saved, pledge -> pledges.put(pledge.id(), pledge));
        this.visits = new HashMap<>(visits);
    }

    static PawnLedger get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** 一座聚落里一类铺子算一家，不论掌柜是第几任。 */
    static String shop(String settlement, Identifier kind) {
        return settlement + "/" + kind;
    }

    private static String visit(String shop, UUID player) {
        return shop + "|" + player;
    }

    Pledge take(String shop, UUID owner, ItemStack goods, long loan, long due) {
        var pledge = new Pledge(UUID.randomUUID(), shop, owner, goods.copy(), loan, due);
        pledges.put(pledge.id(), pledge);
        visits.merge(visit(shop, owner), 1, Integer::sum);
        setDirty();
        return pledge;
    }

    /** 这一笔还当着、没过期才有。 */
    Optional<Pledge> find(UUID id, long now) {
        sweep(now);
        return Optional.ofNullable(pledges.get(id));
    }

    /** 他在这家当着的，先到期的在前。 */
    List<Pledge> owned(String shop, UUID owner, long now) {
        sweep(now);
        return pledges.values().stream().filter(pledge -> pledge.shop().equals(shop) && pledge.owner().equals(owner))
                .sorted(Comparator.comparingLong(Pledge::due).thenComparing(Pledge::id)).toList();
    }

    int visits(String shop, UUID player) {
        return visits.getOrDefault(visit(shop, player), 0);
    }

    void close(UUID id) {
        pledges.remove(id);
        setDirty();
    }

    /** 掌柜死了、铺子关着的这些天不算在当期里，不然没人可找就过了期。 */
    void extend(String shop, long ticks, long now) {
        sweep(now);
        for (var pledge : new ArrayList<>(pledges.values())) {
            if (pledge.shop().equals(shop)) {
                pledges.put(pledge.id(), new Pledge(pledge.id(), shop, pledge.owner(), pledge.goods(), pledge.loan(),
                        pledge.due() + ticks));
                setDirty();
            }
        }
    }

    private void sweep(long now) {
        if (pledges.values().removeIf(pledge -> pledge.due() < now)) {
            setDirty();
        }
    }
}
