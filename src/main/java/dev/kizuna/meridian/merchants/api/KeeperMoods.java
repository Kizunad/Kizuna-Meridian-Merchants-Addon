package dev.kizuna.meridian.merchants.api;

import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;

/**
 * 掌柜脸上的神色谁看得出来。看得出的人，交易界面上方那句招呼后面多一句神色，能猜出这会儿讲价成的把握。
 * 眼下没人看得出；眼窍那边做好以后在这里登记。
 */
public final class KeeperMoods {
    private static volatile Predicate<ServerPlayer> reader = player -> false;

    private KeeperMoods() { }

    /** 登记「这位玩家看不看得出神色」。只在服务端主线程、开界面的那一刻问一次。 */
    public static void readBy(Predicate<ServerPlayer> rule) {
        reader = Objects.requireNonNull(rule);
    }

    public static boolean readable(ServerPlayer player) {
        return reader.test(player);
    }
}
