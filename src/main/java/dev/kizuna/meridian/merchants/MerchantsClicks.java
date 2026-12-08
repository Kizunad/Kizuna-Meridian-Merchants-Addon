package dev.kizuna.meridian.merchants;

import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.level.ServerPlayer;

/** 对话框按钮的点击入口（mixin 包里只认公开类）：只接本仓的动作，别的原样交回去。 */
public final class MerchantsClicks {
    private MerchantsClicks() { }

    public static boolean clicked(ServerPlayer player, ServerboundCustomClickActionPacket packet) {
        return MerchantsMod.COUNTER.clicked(player, packet);
    }
}
