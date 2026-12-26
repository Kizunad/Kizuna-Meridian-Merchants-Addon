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
     * 和这名玩家做买卖：头一回（和每换一日）先摆货，再打开交易界面，招呼那句写在界面上方；不肯做的只说一句。这个人的背囊归货单用，原来的东西会清掉。
     * 死了货和钱都不掉。返回他肯不肯做这笔生意；货单没登记也是不肯。
     */
    public static boolean greet(ServerPlayer player, Mob seller, Identifier wares) {
        return RoadStalls.greet(player, seller, wares);
    }

    /** 这名玩家是不是还开着他的交易界面。走远了、关了界面就不算。 */
    public static boolean trading(ServerPlayer player, Mob seller) {
        return RoadStalls.trading(player, seller);
    }

    /** 他要走了：收起开着的交易界面。 */
    public static void close(ServerPlayer player, Mob seller) {
        RoadStalls.close(player, seller);
    }
}
