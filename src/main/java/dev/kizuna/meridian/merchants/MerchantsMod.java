package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.story.fabric.StoryKillings;
import java.util.Optional;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 城镇商人：在饮马驿站这类聚落里配坐店的掌柜，用钱买现成的成药、兵器、书，也收东西。
 * 给不给做、几成价看玩家的声望（剧情的声望价码规则）；买卖走 Currency 的交易界面和真实账。
 */
public final class MerchantsMod implements ModInitializer {
    public static final String MOD_ID = "meridian_merchants";
    static final String KEY = "merchant." + MOD_ID + ".";
    /** 每秒看一眼在线玩家：走进哪座聚落、走近哪位掌柜。 */
    private static final int PATROL = 20;
    static final ShopCounter COUNTER = new ShopCounter();
    static final SmithBench BENCH = new SmithBench();
    /** 人物页上「杀了城镇掌柜」那一笔：缘由键和品德分（同货郎、鬼市摊主）。 */
    static final String SLAIN_KEEPER = "town_keeper.slain_keeper";
    static final int KILL_KEEPER = -20;

    /** 掌柜背囊里的货和钱、身上的东西全清掉，死了不掉。 */
    static void strip(Mob keeper) {
        // 掉落表也不出东西（技法卷轴之类），免得换一个掌柜再杀一回刷卷轴。
        keeper.addTag(StoryKillings.NO_LOOT);
        if (MobInventories.supports(keeper)) {
            var pack = MobInventories.open(keeper);
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                pack.extract(slot, Integer.MAX_VALUE);
            }
        }
        for (var slot : EquipmentSlot.values()) {
            keeper.setItemSlot(slot, ItemStack.EMPTY);
        }
    }

    @Override
    public void onInitialize() {
        PawnTicket.register();
        OrderSlip.register();
        BENCH.register();
        Haggling.register();
        SmithDeeds.initialize();
        Successors.register();
        ServerLifecycleEvents.SERVER_STARTED.register(MerchantKinds::load);
        ServerLifecycleEvents.SERVER_STARTED.register(SmithOrders::load);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) {
                MerchantKinds.load(server);
                SmithOrders.load(server);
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
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            var reason = entity.getRemovalReason();
            if (reason != null && reason.shouldDestroy()) {
                COUNTER.gone(entity.getUUID());
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> COUNTER.forget(handler.player.getUUID()));
        // 右键掌柜开交易界面（用户 12-27：普通掌柜直接给界面，不做对话），不弹原版的。
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!(entity instanceof Mob mob) || !mob.entityTags().contains(TownShops.KEEPER)) {
                return InteractionResult.PASS;
            }
            // 挨了打正在求饶、逃、躲、往回走的掌柜不做买卖；还走在来店的路上的也不做，等人到了柜台后头。
            if (player instanceof ServerPlayer server && !HumanoidReactions.busy(mob)
                    && HumanoidVisitors.ready(mob)) {
                COUNTER.visit(server, mob);
            }
            return InteractionResult.SUCCESS;
        });
        // 掌柜挨打先求饶，再打就跑出店躲开，隔一日回来坐店（用户 12-15）；能打伤打死（用户 12-18），
        // 挨打的反应由 Humanoid 的伤害回调起。
        HumanoidReactions.define(TownShops.REACTION,
                new HumanoidReactions.Profile(HumanoidReactions.Kind.PLEAD_THEN_FLEE, null, TownShops.BACK, 0, false));
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            // 货在店里、钱在钱匣里，都不跟着人掉（用户 12-18：防刷钱）。
            if (entity instanceof Mob mob && (mob.entityTags().contains(TownShops.KEEPER) || RoadStalls.is(mob))) {
                strip(mob);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity instanceof Mob mob) || !mob.entityTags().contains(TownShops.KEEPER)) {
                return;
            }
            var server = mob.level().getServer();
            var killer = source.getEntity() instanceof ServerPlayer player ? Optional.of(player)
                    : Optional.<ServerPlayer>empty();
            boolean known = TownShops.get(server.overworld()).slain(server.overworld(), mob,
                    killer.map(ServerPlayer::getUUID));
            if (known) {
                killer.ifPresent(player -> StoryKillings.record(player, SLAIN_KEEPER, mob.getUUID(), KILL_KEEPER));
            }
        });
    }
}
