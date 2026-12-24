package dev.kizuna.meridian.merchants.api;

import dev.kizuna.meridian.merchants.RoadStalls;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;

/**
 * 给别的仓用的入口：让一个不坐店的人（走官道的商人）照货单做买卖，价钱和坐店掌柜一样看品德。货单也是一份
 * {@code data/<命名空间>/merchant/<名>.json}，不写 {@code post} 就是不坐店的。只在服务端主线程调。
 */
public final class TravellingStalls {
    private TravellingStalls() { }

    /**
     * 和这名玩家做买卖：头一回（和每换一日）先摆货，再招呼一句、给出看货的按钮。这个人的背囊归货单用，原来的东西会清掉。
     * 死了货和钱都不掉。返回他肯不肯做这笔生意；货单没登记也是不肯。
     */
    public static boolean greet(ServerPlayer player, Mob seller, Identifier wares) {
        return RoadStalls.greet(player, seller, wares);
    }

    /** 这名玩家是不是还在和他看货、谈价。走远了、说了告辞就不算。 */
    public static boolean trading(ServerPlayer player, Mob seller) {
        return RoadStalls.trading(player, seller);
    }

    /** 他要走了：收起还没点的按钮。 */
    public static void close(ServerPlayer player, Mob seller) {
        RoadStalls.close(player, seller);
    }
}
