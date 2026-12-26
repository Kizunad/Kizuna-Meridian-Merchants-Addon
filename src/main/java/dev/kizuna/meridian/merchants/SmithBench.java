package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.human.server.HumanWhetstoneRules;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTempo;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.playeranimation.mobs.MobIdlePoses;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;

/**
 * 铁匠磨客人的兵器：接过去，走到铺子的铁砧前，磨一阵，对着光看看刃口，交还；磨不动的回一次炉。
 * 活记在 {@link SmithLedger}，这里只管人怎么走、怎么做。动作打标签给 PA-Mobs 播，剪辑没进索引就只站着，不借别的。
 */
final class SmithBench {
    /** 铁匠肯磨的兵器。 */
    static final TagKey<Item> WHETS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "smith/whets"));
    /** 铁匠不敢动的：有主人心意在里头的旧物。 */
    static final TagKey<Item> DECLINES = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "smith/declines"));
    /** 店里没有、市面上也买不着的料：定打缺了它，铁匠说的是没处寻，不是叫人凑齐再来。 */
    static final TagKey<Item> SCARCE = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "smith/scarce"));
    /** 正给客人干活：巡视不去改他的站姿。 */
    static final String AT_WORK = "meridian_merchants.at_work";
    static final String WHET_WORK = MobIdlePoses.TAG_PREFIX + "smith_whet";
    static final String REFORGE_WORK = MobIdlePoses.TAG_PREFIX + "smith_reforge";
    private static final String TAKE = MobIdlePoses.GESTURE_PREFIX + "smith_take";
    private static final String SIGHT = MobIdlePoses.GESTURE_PREFIX + "smith_sight";
    private static final String HAND_BACK = MobIdlePoses.GESTURE_PREFIX + "smith_hand_back";
    private static final String STANDING = MobIdlePoses.CALM_PREFIX + "hands_down";
    private static final String PROP = "meridian_merchants_smith_prop";
    private static final String SAY = MerchantsMod.KEY + "smith.";

    /** 铁砧在柜台这么远以内才去砧前干，再远不是这家的。 */
    private static final int REACH = 12;
    private static final int RISE = 3;
    /** 接过兵器先看一眼，再起身。 */
    private static final int TAKING = 40;
    /** 走这么久还没到砧前，就地干活，不让客人干等。 */
    private static final int WALK_LIMIT = 400;
    private static final int SIGHTING = 60;
    private static final int HANDING = 30;
    /** 客人在这么近就当面交还。 */
    private static final double CLOSE = 6;
    private static final int STROKE = 16;
    private static final int BLOW = 24;
    /** 人不在跟前时，过了干活的时长再加这么久也算好了。 */
    private static final int AWAY_MARGIN = 1200;

    enum Phase { TAKING, GOING, WORKING, SIGHTING, HANDING, RETURNING }

    private static final class Work {
        final Mob keeper;
        final SmithLedger.Job job;
        final BlockPos post;
        final float facing;
        final BlockPos anvil;
        final BlockPos spot;
        final int ticks;
        Phase phase = Phase.TAKING;
        int since;

        Work(Mob keeper, SmithLedger.Job job, TownShops.Shop shop, Optional<Bench> bench, int ticks) {
            this.keeper = keeper;
            this.job = job;
            this.post = shop.post();
            this.facing = shop.facing();
            this.anvil = bench.map(Bench::anvil).orElse(null);
            this.spot = bench.map(Bench::spot).orElse(null);
            this.ticks = ticks;
        }

        void to(Phase next) {
            phase = next;
            since = 0;
        }
    }

    record Bench(BlockPos anvil, BlockPos spot) { }

    private final Map<UUID, Work> works = new HashMap<>();

    void register() {
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> works.clear());
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            // 一挨打就撂下活：手里的影子收掉，别让人打落了捡走；兵器还在账上。
            if (entity instanceof Mob mob && mob.entityTags().contains(AT_WORK)) {
                drop(mob);
            }
            return true;
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity item && prop(item.getItem())) {
                level.getServer().execute(item::discard);
            } else if (entity instanceof Mob mob && mob.entityTags().contains(AT_WORK)
                    && !works.containsKey(mob.getUUID())) {
                // 干到一半退了存档：活照账上的时辰算好，人回柜台去。
                level.getServer().execute(() -> resume(level, mob));
            }
        });
    }

    boolean busy(Mob keeper) {
        return works.containsKey(keeper.getUUID());
    }

    Optional<Phase> phase(Mob keeper) {
        return Optional.ofNullable(works.get(keeper.getUUID())).map(work -> work.phase);
    }

    // ---------- 看活 ----------

    /** 这件拿来怎么说：肯磨、要回炉，或者哪样不接。 */
    enum Verdict {
        WHET, REFORGE, EMPTY_HAND("empty_hand"), UNWANTED("unwanted"), DECLINED("declined"), KEEN("keen");

        final String line;

        Verdict() {
            this("");
        }

        Verdict(String line) {
            this.line = line;
        }

        boolean accepted() {
            return line.isEmpty();
        }
    }

    static Verdict look(ItemStack held) {
        if (held.isEmpty()) {
            return Verdict.EMPTY_HAND;
        }
        if (held.is(DECLINES)) {
            return Verdict.DECLINED;
        }
        if (!held.is(WHETS) || !held.isDamageableItem()) {
            return Verdict.UNWANTED;
        }
        if (!held.isDamaged()) {
            return Verdict.KEEN;
        }
        return HumanWhetstoneRules.configured().exhausted(HumanWhetstone.sharpened(held)) ? Verdict.REFORGE
                : Verdict.WHET;
    }

    /** 磨好以后的样子：和自己拿磨石磨一样算一次；回过炉的从头算。 */
    static ItemStack done(ItemStack held, SmithRules rules, boolean reforge) {
        var goods = held.copyWithCount(1);
        goods.setDamageValue(rules.damageAfter(reforge, held.getDamageValue(), held.getMaxDamage()));
        if (reforge) {
            goods.remove(HumanWhetstone.SHARPENED);
        } else {
            goods.set(HumanWhetstone.SHARPENED, HumanWhetstone.sharpened(held) + 1);
        }
        return goods;
    }

    // ---------- 干活 ----------

    /** 收下客人的兵器（调用方已收了钱、从客人手里拿走），起身去砧前。 */
    void begin(ServerPlayer player, Mob keeper, TownShops.Shop shop, SmithRules rules, ItemStack held,
               boolean reforge) {
        var level = player.level();
        // 手臂伤了、累了的铁匠慢些。
        int ticks = HumanoidTempo.attackInterval(keeper, rules.ticks(reforge));
        var job = SmithLedger.get(level).take(PawnLedger.shop(shop.settlement(), shop.kind()), player.getUUID(),
                done(held, rules, reforge), reforge, SmithLedger.now(level) + ticks + AWAY_MARGIN);
        var work = new Work(keeper, job, shop, bench(level, shop.post()), ticks);
        works.put(keeper.getUUID(), work);
        keeper.addTag(AT_WORK);
        pose(keeper, null);
        hold(keeper, held);
        look(keeper, player.position());
        keeper.addTag(TAKE);
    }

    /** 离柜台最近、旁边站得下人的铁砧。 */
    static Optional<Bench> bench(ServerLevel level, BlockPos post) {
        for (var pos : BlockPos.withinManhattan(post, REACH, RISE, REACH)) {
            if (!level.isLoaded(pos) || !level.getBlockState(pos).is(BlockTags.ANVIL)) {
                continue;
            }
            var anvil = pos.immutable();
            var spot = Direction.Plane.HORIZONTAL.stream().map(anvil::relative)
                    .filter(side -> TownShops.standable(level, side))
                    .min(Comparator.comparingDouble(side -> side.distSqr(post)));
            if (spot.isPresent()) {
                return Optional.of(new Bench(anvil, spot.get()));
            }
        }
        return Optional.empty();
    }

    private void tick(MinecraftServer server) {
        for (var work : List.copyOf(works.values())) {
            if (work.keeper.isRemoved() || !work.keeper.isAlive()) {
                works.remove(work.keeper.getUUID());
            } else {
                step(work, (ServerLevel) work.keeper.level());
            }
        }
    }

    private void step(Work work, ServerLevel level) {
        var keeper = work.keeper;
        work.since++;
        switch (work.phase) {
            case TAKING -> {
                if (work.since >= TAKING) {
                    if (work.spot != null) {
                        HumanoidReactions.walkHome(keeper, work.spot);
                    }
                    work.to(Phase.GOING);
                }
            }
            case GOING -> {
                boolean walking = HumanoidReactions.busy(keeper);
                if (walking && work.since < WALK_LIMIT) {
                    return;
                }
                if (walking) {
                    HumanoidReactions.forget(keeper);
                    HumanoidVisitors.halt(keeper);
                }
                if (work.anvil != null) {
                    look(keeper, Vec3.atBottomCenterOf(work.anvil));
                }
                pose(keeper, work.job.reforge() ? REFORGE_WORK : WHET_WORK);
                work.to(Phase.WORKING);
            }
            case WORKING -> {
                strike(work, level);
                if (work.since >= work.ticks) {
                    SmithLedger.get(level).finish(work.job.id(), SmithLedger.now(level));
                    if (work.job.reforge()) {
                        sound(work, level, SoundEvents.FIRE_EXTINGUISH, 0.5f, 1.2f);
                    }
                    keeper.addTag(SIGHT);
                    work.to(Phase.SIGHTING);
                }
            }
            case SIGHTING -> {
                if (work.since >= SIGHTING) {
                    pose(keeper, null);
                    if (!handBack(work, level)) {
                        home(work);
                    }
                }
            }
            case HANDING -> {
                if (work.since >= HANDING) {
                    home(work);
                }
            }
            case RETURNING -> {
                if (!HumanoidReactions.busy(keeper)) {
                    face(keeper, work.facing);
                    rest(keeper);
                    works.remove(keeper.getUUID());
                    owner(work, level).filter(owner -> owner.distanceTo(keeper) <= CLOSE)
                            .ifPresent(owner -> collect(owner, keeper, work.job.shop()));
                }
            }
        }
    }

    private boolean handBack(Work work, ServerLevel level) {
        var owner = owner(work, level).filter(player -> player.distanceTo(work.keeper) <= CLOSE);
        if (owner.isEmpty()) {
            return false;
        }
        look(work.keeper, owner.get().position());
        work.keeper.addTag(HAND_BACK);
        empty(work.keeper);
        collect(owner.get(), work.keeper, work.job.shop());
        work.to(Phase.HANDING);
        return true;
    }

    private void home(Work work) {
        empty(work.keeper);
        HumanoidReactions.walkHome(work.keeper, work.post);
        work.to(Phase.RETURNING);
    }

    private static Optional<ServerPlayer> owner(Work work, ServerLevel level) {
        return Optional.ofNullable(level.getServer().getPlayerList().getPlayer(work.job.owner()))
                .filter(player -> player.level() == level && player.isAlive());
    }

    /** 磨好的都还给他；还了几件。 */
    int collect(ServerPlayer owner, Mob keeper, String shop) {
        var ledger = SmithLedger.get(owner.level());
        var ready = ledger.ready(shop, owner.getUUID(), SmithLedger.now(owner.level()));
        for (var job : ready) {
            ledger.close(job.id());
            say(owner, job.reforge() ? "reforged" : "whetted", job.goods().getHoverName());
            owner.getInventory().placeItemBackInInventory(job.goods().copy());
        }
        return ready.size();
    }

    // ---------- 撂下 ----------

    private void drop(Mob keeper) {
        works.remove(keeper.getUUID());
        empty(keeper);
        pose(keeper, null);
        rest(keeper);
        // 挨打的反应跑完，回的是柜台，不是砧前。
        TownShops.get((ServerLevel) keeper.level()).shop(keeper.getUUID()).ifPresent(shop ->
                HumanoidReactions.assign(keeper, TownShops.REACTION, shop.settlement(), shop.post()));
    }

    private void resume(ServerLevel level, Mob keeper) {
        if (keeper.isRemoved() || works.containsKey(keeper.getUUID())) {
            return;
        }
        drop(keeper);
        TownShops.get(level).shop(keeper.getUUID())
                .ifPresent(shop -> HumanoidReactions.walkHome(keeper, shop.post()));
    }

    private static void rest(Mob keeper) {
        keeper.removeTag(AT_WORK);
        TownShops.kind(keeper).ifPresent(kind -> TownShops.dress(keeper, kind));
    }

    // ---------- 样子 ----------

    /** 干活时垂手站着，再加上这一样活计；null 是没有活计。 */
    private static void pose(Mob keeper, String work) {
        keeper.entityTags().stream().filter(tag -> tag.startsWith(MobIdlePoses.CALM_PREFIX) || tag.equals(WHET_WORK)
                || tag.equals(REFORGE_WORK)).toList().forEach(keeper::removeTag);
        keeper.addTag(STANDING);
        if (work != null) {
            keeper.addTag(work);
        }
    }

    /** 手里拿一件看着像客人那件的东西；只借外观，真的在账上，多不出一把来。 */
    private static void hold(Mob keeper, ItemStack real) {
        var look = new ItemStack(Items.STICK);
        look.set(DataComponents.ITEM_MODEL, real.get(DataComponents.ITEM_MODEL));
        look.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, real.hasFoil());
        var mark = new CompoundTag();
        mark.putBoolean(PROP, true);
        look.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
        keeper.setItemSlot(EquipmentSlot.MAINHAND, look);
        keeper.setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    static boolean prop(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBooleanOr(PROP, false);
    }

    private static void empty(Mob keeper) {
        if (prop(keeper.getMainHandItem())) {
            keeper.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        }
    }

    /** 一下一下的响声和火星；间隔跟着干活的快慢走。 */
    private static void strike(Work work, ServerLevel level) {
        int beat = HumanoidTempo.attackInterval(work.keeper, work.job.reforge() ? BLOW : STROKE);
        if (work.since % beat != beat / 2) {
            return;
        }
        float pitch = level.getRandom().nextFloat() * 0.2f;
        if (work.job.reforge()) {
            sound(work, level, SoundEvents.ANVIL_PLACE, 0.35f, 1.1f + pitch);
        } else {
            sound(work, level, SoundEvents.GRINDSTONE_USE, 0.35f, 1.3f + pitch);
        }
        var at = at(work);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, at.x, at.y, at.z, work.job.reforge() ? 8 : 3, 0.1, 0.05, 0.1,
                0.02);
    }

    private static void sound(Work work, ServerLevel level, SoundEvent sound, float volume,
                              float pitch) {
        var at = at(work);
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.NEUTRAL, volume, pitch);
    }

    private static Vec3 at(Work work) {
        if (work.anvil != null && work.keeper.position().closerThan(Vec3.atBottomCenterOf(work.anvil), 2)) {
            return Vec3.atBottomCenterOf(work.anvil).add(0, 1.05, 0);
        }
        return work.keeper.position().add(work.keeper.getLookAngle().scale(0.5)).add(0, 1, 0);
    }

    private static void look(Mob keeper, Vec3 at) {
        var way = at.subtract(keeper.position());
        face(keeper, (float) (Mth.atan2(way.z, way.x) * Mth.RAD_TO_DEG) - 90);
    }

    private static void face(Mob keeper, float yaw) {
        keeper.setYRot(yaw);
        keeper.setYHeadRot(yaw);
        keeper.setYBodyRot(yaw);
    }

    /** 磨刀的话：会磨的铁匠都用这一套。 */
    static void say(ServerPlayer player, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(SAY + suffix, args)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }
}
