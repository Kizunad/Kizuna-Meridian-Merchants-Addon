package dev.kizuna.meridian.merchants;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;

/**
 * 城镇商人：在饮马驿站这类聚落里配坐店的掌柜，用钱买现成的成药、兵器、书，也收东西。
 * 给不给做、几成价看玩家的声望（剧情的声望价码规则）；买卖走对话框和 Currency 的真实账。
 */
public final class MerchantsMod implements ModInitializer {
    public static final String MOD_ID = "meridian_merchants";
    static final String KEY = "merchant." + MOD_ID + ".";
    /** 每秒看一眼在线玩家：走进哪座聚落、走近哪位掌柜。 */
    private static final int PATROL = 20;
    static final ShopCounter COUNTER = new ShopCounter();

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(MerchantKinds::load);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) {
                MerchantKinds.load(server);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % PATROL != 0) {
                return;
            }
            var overworld = server.overworld();
            var shops = TownShops.get(overworld);
            for (var player : server.getPlayerList().getPlayers()) {
                if (player.level().dimension() != Level.OVERWORLD || player.isSpectator()) {
                    continue;
                }
                shops.patrol(overworld, player);
                COUNTER.tick(player);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> COUNTER.forget(handler.player.getUUID()));
        // 潜行右键掌柜开口；不潜行也不弹原版的交易界面。
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !mob.entityTags().contains(TownShops.KEEPER)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer server && player.isShiftKeyDown()) {
                COUNTER.greet(server, mob);
            }
            return InteractionResult.SUCCESS;
        });
        // 坐店的掌柜打不得也伤不着：第一刀不做动手的后果（黑店那刀一起定）。
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                entity instanceof Mob mob && mob.entityTags().contains(TownShops.KEEPER)
                        ? InteractionResult.FAIL : InteractionResult.PASS);
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !entity.entityTags().contains(TownShops.KEEPER));
    }
}
