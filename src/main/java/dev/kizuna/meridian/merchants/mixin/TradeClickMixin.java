package dev.kizuna.meridian.merchants.mixin;

import dev.kizuna.meridian.merchants.MerchantsClicks;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class TradeClickMixin {
    // 和剧情的对话点击同一个落点：原版在此之前已切到服务端线程，转发给 MinecraftServer 后就不带连接身份了。
    @Inject(method = "handleCustomClickAction", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;handleCustomClickAction("
                    + "Lnet/minecraft/resources/Identifier;Ljava/util/Optional;)V"))
    private void meridianMerchants$trade(ServerboundCustomClickActionPacket packet, CallbackInfo callback) {
        if ((Object) this instanceof ServerGamePacketListenerImpl play && MerchantsClicks.clicked(play.player, packet)) {
            callback.cancel();
        }
    }
}
