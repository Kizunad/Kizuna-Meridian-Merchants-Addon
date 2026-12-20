package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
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
            // 挨了打正在求饶、逃、躲、往回走的掌柜不做买卖；还走在来店的路上的也不做，等人到了柜台后头。
            if (player instanceof ServerPlayer server && player.isShiftKeyDown() && !HumanoidReactions.busy(mob)
                    && HumanoidVisitors.ready(mob)) {
                COUNTER.greet(server, mob);
            }
            return InteractionResult.SUCCESS;
        });
        // 坐店的掌柜照旧伤不着（能不能打伤待用户定，会话仓 npc-react/INVENTORY.md 问题 2），
        // 但不再站着挨打（用户 12-15）：先求饶，再打就跑出店躲开，隔一日回来坐店。
        HumanoidReactions.define(TownShops.REACTION,
                new HumanoidReactions.Profile(HumanoidReactions.Kind.PLEAD_THEN_FLEE, null, TownShops.BACK, 0, false));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!entity.entityTags().contains(TownShops.KEEPER)) {
                return true;
            }
            if (entity instanceof Mob mob && source.getEntity() instanceof LivingEntity attacker) {
                HumanoidReactions.provoke(mob, attacker);
            }
            return false;
        });
    }
}
