package dev.kizuna.meridian.merchants;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 铁匠手上客人的兵器：交出去的那一刻就记进来，存的是磨好以后的样子，铁匠手里拿的只是个影子。
 * 磨到一半客人走了、存档退了、铁匠死了，兵器都还在；账记在铺子名下，换了掌柜照样还。
 */
final class SmithLedger extends SavedData {
    /**
     * 一件活。
     *
     * @param shop 哪家铺子，见 {@link PawnLedger#shop}
     * @param goods 磨好以后的兵器
     * @param ready 主世界游戏时间过了这一刻，人不在跟前也算磨好了
     */
    record Job(UUID id, String shop, UUID owner, ItemStack goods, boolean reforge, long ready) {
        private static final Codec<Job> CODEC = RecordCodecBuilder.create(b -> b.group(
                UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(Job::id),
                Codec.STRING.fieldOf("shop").forGetter(Job::shop),
                UUIDUtil.STRING_CODEC.fieldOf("owner").forGetter(Job::owner),
                ItemStack.CODEC.fieldOf("goods").forGetter(Job::goods),
                Codec.BOOL.fieldOf("reforge").forGetter(Job::reforge),
                Codec.LONG.fieldOf("ready").forGetter(Job::ready)).apply(b, Job::new));
    }

    static final Codec<SmithLedger> CODEC = KeptEntries.codec(Job.CODEC)
            .xmap(SmithLedger::new, ledger -> KeptEntries.join(ledger.jobs.values(), ledger.unread));
    static final SavedDataType<SmithLedger> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_merchants:smith_jobs_v1"), () -> new SmithLedger(List.of()), CODEC, null);

    private final Map<UUID, Job> jobs = new HashMap<>();
    /** 读不出的几条，原样留着。 */
    private final List<Dynamic<?>> unread;

    private SmithLedger(List<Either<Job, Dynamic<?>>> saved) {
        unread = KeptEntries.split("铁匠代管兵器的账", saved, job -> jobs.put(job.id(), job));
    }

    static SmithLedger get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    static long now(ServerLevel level) {
        return level.getServer().overworld().getGameTime();
    }

    Job take(String shop, UUID owner, ItemStack goods, boolean reforge, long ready) {
        var job = new Job(UUID.randomUUID(), shop, owner, goods.copy(), reforge, ready);
        jobs.put(job.id(), job);
        setDirty();
        return job;
    }

    /** 当面磨好了：现在就能拿。 */
    void finish(UUID id, long now) {
        jobs.computeIfPresent(id, (key, job) ->
                new Job(key, job.shop(), job.owner(), job.goods(), job.reforge(), Math.min(now, job.ready())));
        setDirty();
    }

    /** 这位客人在这家磨好了、还没拿走的。 */
    List<Job> ready(String shop, UUID owner, long now) {
        return owned(shop, owner).stream().filter(job -> job.ready() <= now).toList();
    }

    List<Job> owned(String shop, UUID owner) {
        return jobs.values().stream().filter(job -> job.shop().equals(shop) && job.owner().equals(owner))
                .sorted(Comparator.comparingLong(Job::ready).thenComparing(Job::id)).toList();
    }

    void close(UUID id) {
        jobs.remove(id);
        setDirty();
    }
}
