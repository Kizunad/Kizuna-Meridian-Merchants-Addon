package dev.kizuna.meridian.merchants;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import org.slf4j.LoggerFactory;

/**
 * 账本逐条读：认不出的那一条（里头的物品改了名、撤了）原样留底，存盘时原样写回，别的照常；
 * 物品哪天回来了，下次开服又读得出。
 */
final class KeptEntries {
    private KeptEntries() { }

    static <T> Codec<List<Either<T, Dynamic<?>>>> codec(Codec<T> entry) {
        return Codec.either(entry, Codec.PASSTHROUGH).listOf();
    }

    /** 读得出的逐条交给 {@code accept}，返回留底的那几条，每条记一行错误。 */
    static <T> List<Dynamic<?>> split(String ledger, List<Either<T, Dynamic<?>>> saved, Consumer<T> accept) {
        var unread = new ArrayList<Dynamic<?>>();
        for (var entry : saved) {
            entry.ifLeft(accept).ifRight(raw -> {
                LoggerFactory.getLogger(MerchantsMod.MOD_ID).error("{}里有一条读不出，原样留着：{}", ledger, raw.getValue());
                unread.add(raw);
            });
        }
        return List.copyOf(unread);
    }

    static <T> List<Either<T, Dynamic<?>>> join(Collection<T> entries, List<Dynamic<?>> unread) {
        var all = new ArrayList<Either<T, Dynamic<?>>>();
        entries.forEach(entry -> all.add(Either.left(entry)));
        unread.forEach(raw -> all.add(Either.right(raw)));
        return all;
    }
}
