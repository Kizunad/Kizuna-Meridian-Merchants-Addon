package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.human.server.HumanWhetstoneRules;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidTempo;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import dev.kizuna.playeranimation.mobs.MobClipIndex;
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
 * 活记在 {@link SmithLedger}，这里只管人怎么走、怎么做。动作打标签给 PA-Mobs 播；手里拿什么、响声、火星、干了多久都看他
 * 此刻播到哪一段第几刻（{@link Act}），被人撞开重新起手也对得上。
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
    private static final String TAKE = "smith_take";
    private static final String SIGHT = "smith_sight";
    private static final String HAND_BACK = "smith_hand_back";
    private static final String GESTURE_CLIP = "gesture_";
    private static final String WHET_CLIP = "idle_smith_whet";
    private static final String REFORGE_CLIP = "idle_smith_reforge";
    private static final String ENTER = "_enter";
    private static final String EXIT = "_exit";
    private static final String ROBED = "_robed";
    private static final Identifier WHETSTONE = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "smith_whetstone");
    private static final Identifier HAMMER = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "smith_hammer");
    private static final String STANDING = MobIdlePoses.CALM_PREFIX + "hands_down";
    private static final String PROP = "meridian_merchants_smith_prop";
    private static final String SAY = MerchantsMod.KEY + "smith.";

    /** 铁砧在柜台这么远以内才去砧前干，再远不是这家的。 */
    private static final int REACH = 12;
    private static final int RISE = 3;
    /** 手势、收势最多等这么久：没播成（被挤开、骑上了东西）就往下走，不让客人干等。 */
    private static final int ACT_LIMIT = 120;
    /** 走去砧前，这么久没往前挪动就算过不去，就地干活，不让客人干等。 */
    private static final int WALK_LIMIT = 400;
    /** 往前挪了这么远才算有进展：顶着人蹭过去的也算。 */
    private static final double HEADWAY = 0.5;
    /** 被客人挡住这么久，开口请他让一让。 */
    private static final int ASK_AFTER = 20;
    private static final double IN_THE_WAY = 1.6;
    /** 客人在这么近就当面交还。 */
    private static final double CLOSE = 6;
    // 以下都是剪辑里的刻数：磨刀 16 刻一下，锻打 24 刻一锤，正中那刻出响。
    private static final int STROKE = 16;
    private static final int BLOW = 24;
    private static final int GRASP = 7;
    private static final int STONE_OUT = 4;
    private static final int STONE_AWAY = 8;
    private static final int BLADE_ACROSS = 8;
    private static final int HAMMER_UP = 16;
    private static final int HAMMER_DOWN = 6;
    private static final int BLADE_RETURNED = 11;
    private static final int LET_GO = 18;
    /** 干活总算不上时（一直被挤开）按这个倍数的时长收工。 */
    private static final int PATIENCE = 3;
    /** 人不在跟前时，过了干活的时长再加这么久也算好了。 */
    private static final int AWAY_MARGIN = 1200;

    enum Phase { TAKING, GOING, WORKING, SIGHTING, STOWING, HANDING, RETURNING }

    /** 他此刻播的那一段（去掉身形后缀）和播到第几刻；没有在播是空名。 */
    private record Act(String clip, int age) {
        static final Act NONE = new Act("", 0);

        static Act of(Mob keeper) {
            long now = keeper.level().getGameTime();
            return MobAnimationServer.snapshot(keeper).stream().filter(request -> request.hasPlay())
                    .map(request -> request.getPlay())
                    .filter(play -> play.getAnimationId().contains("smith_"))
                    .map(play -> new Act(play.getAnimationId().replace(ROBED, ""), (int) (now - play.getStartTick())))
                    .findFirst().orElse(NONE);
        }

        boolean gesture(String name) {
            return clip.equals(GESTURE_CLIP + name);
        }
    }

    private static final class Work {
        final Mob keeper;
        final SmithLedger.Job job;
        final BlockPos post;
        final float facing;
        final BlockPos anvil;
        final BlockPos spot;
        final ItemStack blade;
        /** 循环段至少播这么多刻。 */
        final int ticks;
        Phase phase = Phase.TAKING;
        int since;
        /** 循环段已经播了多少刻。 */
        int worked;
        /** 这一步要的那段已经起播过。 */
        boolean started;
        /** 走去砧前：离得最近时还差几格，从那以后又过了几刻，请人让过路没有。 */
        double nearest = Double.MAX_VALUE;
        int stalled;
        boolean asked;

        Work(Mob keeper, SmithLedger.Job job, TownShops.Shop shop, Optional<Bench> bench, ItemStack blade,
             int ticks) {
            this.keeper = keeper;
            this.job = job;
            this.post = shop.post();
            this.facing = shop.facing();
            this.anvil = bench.map(Bench::anvil).orElse(null);
            this.spot = bench.map(Bench::spot).orElse(null);
            this.blade = blade;
            this.ticks = ticks;
        }

        String clip() {
            return job.reforge() ? REFORGE_CLIP : WHET_CLIP;
        }

        /** 要的那段播过、又播完了；等太久也算。 */
        boolean over(boolean playing) {
            started |= playing;
            return started && !playing || since >= ACT_LIMIT;
        }

        /** 又走了一刻；多久没往前挪了。 */
        int stalled() {
            double left = spot == null ? 0 : Math.sqrt(keeper.distanceToSqr(Vec3.atBottomCenterOf(spot)));
            if (left <= nearest - HEADWAY) {
                nearest = left;
                stalled = 0;
            }
            return ++stalled;
        }

        void to(Phase next) {
            phase = next;
            since = 0;
            started = false;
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
        var work = new Work(keeper, job, shop, bench(level, shop.post()), look(held, held.get(DataComponents.ITEM_MODEL)), ticks);
        works.put(keeper.getUUID(), work);
        keeper.addTag(AT_WORK);
        pose(keeper, null);
        look(keeper, player.position());
        gesture(keeper, TAKE);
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
        var act = Act.of(keeper);
        work.since++;
        carry(work, act);
        switch (work.phase) {
            case TAKING -> {
                if (work.over(act.gesture(TAKE))) {
                    if (work.spot != null) {
                        HumanoidReactions.walkHome(keeper, work.spot);
                    }
                    work.to(Phase.GOING);
                }
            }
            case GOING -> {
                boolean walking = HumanoidReactions.busy(keeper);
                if (walking) {
                    int stalled = work.stalled();
                    if (stalled >= ASK_AFTER && !work.asked) {
                        owner(work, level).filter(player -> player.distanceTo(keeper) <= IN_THE_WAY).ifPresent(player -> {
                            work.asked = true;
                            say(player, "make_way");
                        });
                    }
                    if (stalled < WALK_LIMIT) {
                        return;
                    }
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
                strike(work, act, level);
                boolean looping = act.clip().equals(work.clip());
                if (looping) {
                    work.worked++;
                }
                // 在一轮循环的末尾收手，接下一段才不跳。
                int loop = MobClipIndex.ticks(work.clip()).orElse(1);
                if (work.worked >= work.ticks && looping && act.age() % loop == loop - 1
                        || work.since >= work.ticks * PATIENCE + ACT_LIMIT) {
                    SmithLedger.get(level).finish(work.job.id(), SmithLedger.now(level));
                    if (work.job.reforge()) {
                        // 收势里放下锤、兵器换回右手，不再对光看：那一段的起手是磨刀的底姿。
                        sound(work, level, SoundEvents.FIRE_EXTINGUISH, 0.5f, 1.2f);
                        pose(keeper, null);
                        work.to(Phase.STOWING);
                    } else {
                        gesture(keeper, SIGHT);
                        work.to(Phase.SIGHTING);
                    }
                }
            }
            case SIGHTING -> {
                boolean sighting = act.gesture(SIGHT);
                if (sighting && !work.started) {
                    // 看着的时候撤掉活计：看完直接收势，不再磨一轮。
                    pose(keeper, null);
                }
                if (work.over(sighting)) {
                    pose(keeper, null);
                    work.to(Phase.STOWING);
                }
            }
            case STOWING -> {
                if (work.over(act.clip().equals(work.clip() + EXIT)) && !handBack(work, level)) {
                    home(work);
                }
            }
            case HANDING -> {
                boolean handing = act.gesture(HAND_BACK);
                if (handing && act.age() == LET_GO) {
                    present(work, level);
                }
                if (work.over(handing)) {
                    home(work);
                }
            }
            case RETURNING -> {
                if (!HumanoidReactions.busy(keeper)) {
                    face(keeper, work.facing);
                    rest(keeper);
                    works.remove(keeper.getUUID());
                    present(work, level);
                }
            }
        }
    }

    /** 两只手里各是什么，全看播到哪一段第几刻。 */
    private static void carry(Work work, Act act) {
        var main = work.blade;
        var off = ItemStack.EMPTY;
        int age = act.age();
        switch (act.clip()) {
            case GESTURE_CLIP + TAKE -> main = age < GRASP ? ItemStack.EMPTY : work.blade;
            case WHET_CLIP + ENTER -> off = age < STONE_OUT ? ItemStack.EMPTY : tool(WHETSTONE);
            case WHET_CLIP, GESTURE_CLIP + SIGHT -> off = tool(WHETSTONE);
            case WHET_CLIP + EXIT -> off = age < STONE_AWAY ? tool(WHETSTONE) : ItemStack.EMPTY;
            case REFORGE_CLIP + ENTER -> {
                if (age >= BLADE_ACROSS) {
                    main = age < HAMMER_UP ? ItemStack.EMPTY : tool(HAMMER);
                    off = work.blade;
                }
            }
            case REFORGE_CLIP -> {
                main = tool(HAMMER);
                off = work.blade;
            }
            case REFORGE_CLIP + EXIT -> {
                if (age < BLADE_RETURNED) {
                    main = age < HAMMER_DOWN ? tool(HAMMER) : ItemStack.EMPTY;
                    off = work.blade;
                }
            }
            case GESTURE_CLIP + HAND_BACK -> main = age < LET_GO ? work.blade : ItemStack.EMPTY;
            default -> {
                // 还没伸手接、已经递出去或往回走时手是空的，其余时候右手提着。
                if (work.phase == Phase.TAKING && !work.started || work.phase == Phase.RETURNING
                        || work.phase == Phase.HANDING && work.started) {
                    main = ItemStack.EMPTY;
                }
            }
        }
        hold(work.keeper, EquipmentSlot.MAINHAND, main);
        hold(work.keeper, EquipmentSlot.OFFHAND, off);
    }

    private boolean handBack(Work work, ServerLevel level) {
        var owner = near(work, level);
        if (owner.isEmpty()) {
            return false;
        }
        look(work.keeper, owner.get().position());
        gesture(work.keeper, HAND_BACK);
        work.to(Phase.HANDING);
        return true;
    }

    /** 客人还在跟前就把磨好的给他；走开了的留在账上，再来时取。 */
    private void present(Work work, ServerLevel level) {
        near(work, level).ifPresent(owner -> collect(owner, work.keeper, work.job.shop()));
    }

    private static Optional<ServerPlayer> near(Work work, ServerLevel level) {
        return owner(work, level).filter(player -> player.distanceTo(work.keeper) <= CLOSE);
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

    /** 换成这一样活计；null 是垂手站着。两样标签不能同时有，不然 PA-Mobs 当他要轮着摆，磨到一半会歇手。 */
    private static void pose(Mob keeper, String work) {
        keeper.entityTags().stream().filter(tag -> tag.startsWith(MobIdlePoses.CALM_PREFIX) || tag.equals(WHET_WORK)
                || tag.equals(REFORGE_WORK)).toList().forEach(keeper::removeTag);
        keeper.addTag(work == null ? STANDING : work);
    }

    private static void gesture(Mob keeper, String name) {
        keeper.addTag(MobIdlePoses.GESTURE_PREFIX + name);
    }

    /** 看着像 model 那件的东西；只有外观，真的在账上，多不出一把来。 */
    private static ItemStack look(ItemStack real, Identifier model) {
        var look = new ItemStack(Items.STICK);
        look.set(DataComponents.ITEM_MODEL, model);
        look.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, real.hasFoil());
        var mark = new CompoundTag();
        mark.putBoolean(PROP, true);
        look.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
        return look;
    }

    private static ItemStack tool(Identifier model) {
        return look(ItemStack.EMPTY, model);
    }

    private static void hold(Mob keeper, EquipmentSlot slot, ItemStack shown) {
        var held = keeper.getItemBySlot(slot);
        if (ItemStack.matches(held, shown) || shown.isEmpty() && !prop(held)) {
            return;
        }
        keeper.setItemSlot(slot, shown.copy());
        keeper.setDropChance(slot, 0);
    }

    static boolean prop(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBooleanOr(PROP, false);
    }

    private static void empty(Mob keeper) {
        hold(keeper, EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        hold(keeper, EquipmentSlot.OFFHAND, ItemStack.EMPTY);
    }

    /** 刃推到半程、锤落下来那一刻出响、迸火星；起手时兵器搁上砧面只轻轻一声。 */
    private static void strike(Work work, Act act, ServerLevel level) {
        int beat = work.job.reforge() ? BLOW : STROKE;
        if (act.age() % beat != beat / 2) {
            return;
        }
        float pitch = level.getRandom().nextFloat() * 0.2f;
        if (act.clip().equals(work.clip() + ENTER)) {
            sound(work, level, SoundEvents.CHAIN_PLACE, 0.4f, 0.9f + pitch);
            return;
        }
        if (!act.clip().equals(work.clip())) {
            return;
        }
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
