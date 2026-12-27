package dev.kizuna.meridian.merchants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.wildhouses.api.WildHouse;
import dev.kizuna.meridian.wildhouses.api.WildSettlements;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import dev.kizuna.meridian.timeline.server.Report;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 掌柜在屋里柜台后头入座、穿上登记的皮肤、打上自己那种平和站姿（不摆拳架）；正式登记的三类掌柜都坐饮马驿站、
 * 皮肤和站姿各不相同，每档会说的话中英都有。
 */
public final class ShopSeatGameTest {
    private static final List<String> SHIPPED = List.of("apothecary", "weaponsmith", "bookseller");

    @GameTest(maxTicks = 100)
    public void keeperSitsTwoStepsInsideTheDoorFacingOut(GameTestHelper test) {
        var level = test.getLevel();
        var door = test.absolutePos(new BlockPos(2, 1, 0));
        var floor = BoundingBox.fromCorners(test.absolutePos(new BlockPos(0, 0, 0)), test.absolutePos(new BlockPos(4, 3, 4)));
        for (var pos : BlockPos.betweenClosed(floor.minX(), floor.minY(), floor.minZ(), floor.maxX(), floor.minY(), floor.maxZ())) {
            level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
        }
        var house = new WildHouse("counter", floor, door, Direction.NORTH, true /* door */);
        var post = TownShops.post(level, house).orElseThrow();
        test.assertTrue(post.equals(door.south(2)), "站位不在门里两格：" + post + "，门在 " + door);
        var kind = MerchantKinds.get(ShopFixture.NEUTRAL).orElseThrow();
        var keeper = TownShops.get(level).seat(level, "gametest@seat/" + door.asLong(), house, kind).orElseThrow();
        test.assertTrue(keeper.blockPosition().equals(post), "掌柜没坐到站位上");
        test.assertTrue(Math.abs(keeper.getYRot() - Direction.NORTH.toYRot()) < 1, "掌柜没朝门外");
        test.assertTrue(TownShops.kind(keeper).map(MerchantKind::id).equals(java.util.Optional.of(kind.id())),
                "实体标签认不出是哪类掌柜");
        test.assertTrue(kind.skin().equals(keeper.getAttached(StorySkins.SKIN)),
                "掌柜没穿登记的皮肤：" + keeper.getAttached(StorySkins.SKIN));
        test.assertTrue(keeper.entityTags().contains(TownShops.CALM_PREFIX + kind.calm()),
                "掌柜没打登记的平和站姿：" + keeper.entityTags());
        test.assertTrue(keeper.entityTags().stream().filter(tag -> tag.startsWith(TownShops.CALM_PREFIX)).count() == 1,
                "掌柜打了不止一种平和站姿：" + keeper.entityTags());
        test.assertTrue(keeper.entityTags().contains(TownShops.PLAYER_SKELETON), "穿了皮肤的掌柜没打玩家骨架标签");
        // 同一人再请一次：认已在场的那位，不另生一个。
        var again = TownShops.get(level).seat(level, "gametest@seat/" + door.asLong(), house, kind).orElseThrow();
        test.assertTrue(again == keeper, "同一位掌柜又生了一个");
        keeper.discard();
        test.succeed();
    }

    @GameTest(maxTicks = 1800)
    public void keeperWalksInWhenTheCounterIsWatched(GameTestHelper test) {
        // 玩家已站在店里、看着柜台时掌柜不许当面冒出来（用户 12-15、orch 12-16 11:34）：
        // 从玩家看不见的远处生成、走进来站到柜台后头；走到前不做买卖。
        // 场子放在远处自己载的平地上：测试格位四周挨着别的用例的台子，用例一多就可能把掌柜的路全堵死（12-17、12-27）。
        var level = test.getLevel();
        var column = test.absolutePos(BlockPos.ZERO).offset(-APART, 0, APART);
        // 测试里的客人不带区块加载；正式玩家视距内的区块本来就在，掌柜要从 24–48 格外的暗处走来，先把那一圈载上。
        var forced = forceAround(level, column);
        var post = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        var front = post.east(4);
        level.setBlockAndUpdate(front.below(), Blocks.STONE.defaultBlockState());
        var opened = new ShopFixture[1];
        var problems = new java.util.ArrayList<String>();
        var spawned = new net.minecraft.world.phys.Vec3[1];
        var last = new net.minecraft.world.phys.Vec3[1];
        test.succeedWhen(() -> {
            if (opened[0] == null) {
                // 刚强制的区块过几刻实体才跑起来，在那以前掌柜坐不下。
                test.assertTrue(level.isPositionEntityTicking(post), "远处的场子还没载好：" + post.toShortString());
                opened[0] = new ShopFixture(test, ShopFixture.NEUTRAL, 0, post);
                opened[0].keeper.discard();
            }
            var shop = opened[0];
            // 每刻把客人摆回柜台前、看着柜台：假玩家的挪位和视线会被连接那头拉回去，只摆一次会悄悄转开。
            stand(shop, front, net.minecraft.world.phys.Vec3.atCenterOf(post));
            if (spawned[0] == null && !HumanoidVisitors.seen(level, post)) {
                problems.add("前提不成立：看着柜台却看不见站位 " + where(shop));
            }
            var keeper = TownShops.get(level).seat(level, shop.player, shop.settlement, post, 0, shop.kind);
            if (keeper.isPresent() && spawned[0] == null) {
                var mob = keeper.get();
                spawned[0] = mob.position();
                if (HumanoidVisitors.seen(level, mob.blockPosition())) {
                    problems.add("掌柜在客人看得见的地方现身：" + mob.blockPosition().toShortString());
                }
                if (mob.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(post)) < 16) {
                    problems.add("掌柜现身处离柜台太近：" + mob.blockPosition().toShortString());
                }
                if (HumanoidVisitors.ready(mob)) {
                    problems.add("掌柜一现身就算到了柜台");
                }
            }
            if (keeper.isPresent() && last[0] != null && keeper.get().position().distanceTo(last[0]) >= 2) {
                problems.add("掌柜一刻挪了 " + Math.round(keeper.get().position().distanceTo(last[0])) + " 格");
            }
            last[0] = keeper.map(net.minecraft.world.entity.Mob::position).orElse(null);
            test.assertTrue(problems.isEmpty(), String.join("；", problems));
            test.assertTrue(keeper.isPresent() && HumanoidVisitors.ready(keeper.get()), "等掌柜走到柜台后头：掌柜 "
                    + keeper.map(mob -> mob.blockPosition().toShortString()) + "，走来 "
                    + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(shop.keeper.getUUID()) + "，" + where(shop));
            test.assertTrue(keeper.get().position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(post)) <= 1.0,
                    "掌柜没站到柜台后头：" + keeper.get().blockPosition().toShortString());
            keeper.get().discard();
            release(level, forced);
            shop.close();
        });
    }

    /**
     * 玩家全程盯着柜台 1200 刻：掌柜绝不当面站上去（orch 12-16 20:14），要么从背后的暗处走来，要么等背过身那一刻才站好。
     * 场子放在远处自己载的一小片平地上，柜台就在地面。原先放在测试格位里，站位悬在离地 7 格的石头上、没有路：同批
     * {@link #keeperWalksInWhenTheCounterIsWatched} 把四周区块载进来以后，掌柜找得到远处走来，却卡在站位正下方，
     * 走满 1200 刻才放弃，这条就超时（12-16、12-17、12-22 偶发红）。
     */
    @GameTest(maxTicks = STARE + 1200)
    public void keeperNeverPopsUpWhileTheCounterIsStaredAt(GameTestHelper test) {
        var level = test.getLevel();
        var column = test.absolutePos(BlockPos.ZERO).offset(APART, 0, APART);
        var forced = forceAround(level, column);
        var post = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
        var opened = new ShopFixture[1];
        var front = post.east(4);
        level.setBlockAndUpdate(front.below(), Blocks.STONE.defaultBlockState());
        var problems = new java.util.ArrayList<String>();
        var first = new boolean[1];
        var started = new long[1];
        test.succeedWhen(() -> {
            if (opened[0] == null) {
                // 刚强制的区块过几刻实体才跑起来，在那以前掌柜坐不下。
                test.assertTrue(level.isPositionEntityTicking(post), "远处的场子还没载好：" + post.toShortString());
                opened[0] = new ShopFixture(test, ShopFixture.NEUTRAL, 0, post);
                opened[0].keeper.discard();
                started[0] = level.getGameTime();
            }
            var shop = opened[0];
            long start = started[0];
            boolean staring = level.getGameTime() - start < STARE;
            var counter = net.minecraft.world.phys.Vec3.atCenterOf(post);
            var eye = net.minecraft.world.phys.Vec3.atBottomCenterOf(front).add(0, shop.player.getEyeHeight(), 0);
            // 前 STARE 刻每刻都站在柜台前正对柜台；之后背过身去。
            stand(shop, front, staring ? counter : eye.add(eye.subtract(counter)));
            if (staring && !HumanoidVisitors.seen(level, post) && problems.isEmpty()) {
                problems.add("前提不成立：盯着柜台却看不见站位 " + where(shop) + "，站位 " + post.toShortString()
                        + "，第 " + (level.getGameTime() - start) + " 刻");
            }
            var keeper = TownShops.get(level).seat(level, shop.player, shop.settlement, post, 0, shop.kind);
            if (keeper.isPresent() && !first[0]) {
                first[0] = true;
                if (HumanoidVisitors.seen(level, keeper.get().blockPosition())) {
                    problems.add("掌柜在客人看得见的地方现身：" + keeper.get().blockPosition().toShortString()
                            + "，盯了 " + (level.getGameTime() - start) + " 刻");
                }
            }
            test.assertTrue(problems.isEmpty(), String.join("；", problems));
            test.assertTrue(!staring && keeper.isPresent() && HumanoidVisitors.ready(keeper.get()),
                    "等背过身后掌柜站好：站位有人看得见 " + HumanoidVisitors.seen(level, post) + "，站位 tick "
                            + level.isPositionEntityTicking(post) + "，强制 "
                            + level.getForceLoadedChunks().contains(net.minecraft.world.level.ChunkPos.containing(post).pack())
                            + "，掌柜 " + keeper.map(mob -> mob.blockPosition().toShortString() + " ready "
                                    + HumanoidVisitors.ready(mob)) + "，走来 "
                            + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(
                                    TownShops.merchantId(shop.settlement, shop.kind.id())) + "，" + where(shop));
            keeper.get().discard();
            release(level, forced);
            shop.close();
        });
    }

    private static final int STARE = 1200;
    /** 离测试格位这么远，不和同批别的用例的场子碰上；两条用例各占一边。 */
    private static final int APART = 4096;

    /** 把客人摆到 {@code feet}、看向 {@code target}。 */
    private static void stand(ShopFixture shop, BlockPos feet, net.minecraft.world.phys.Vec3 target) {
        var player = shop.player;
        player.teleportTo(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target);
    }

    private static String where(ShopFixture shop) {
        var player = shop.player;
        return "客人在 " + player.blockPosition().toShortString() + " 朝 " + Math.round(player.getYRot()) + "/"
                + Math.round(player.getXRot()) + " 脚下 " + player.level().getBlockState(player.blockPosition()).getBlock()
                + " 眼前 " + player.level().getBlockState(BlockPos.containing(player.getEyePosition())).getBlock();
    }

    /**
     * 掌柜走来的那一圈（站位四周 4 个区块）强制载入，返回这次新强制的那些。原本就强制着的（GameTest 给同批别的用例的结构
     * 强制的区块）不记：12-17 一遍里这条过了以后把四周一圈全撤了强制，连 15 格外同批「盯着柜台」那条的站位区块也撤了，
     * 那边站位不再 tick，掌柜一直请不来。
     */
    private static java.util.List<net.minecraft.world.level.ChunkPos> forceAround(net.minecraft.server.level.ServerLevel level,
                                                                                 BlockPos post) {
        var mine = new java.util.ArrayList<net.minecraft.world.level.ChunkPos>();
        for (int dx = -WALK_CHUNKS; dx <= WALK_CHUNKS; dx++) {
            for (int dz = -WALK_CHUNKS; dz <= WALK_CHUNKS; dz++) {
                var chunk = new net.minecraft.world.level.ChunkPos((post.getX() >> 4) + dx, (post.getZ() >> 4) + dz);
                if (level.setChunkForced(chunk.x(), chunk.z(), true)) {
                    mine.add(chunk);
                }
            }
        }
        return mine;
    }

    /** 只撤 {@link #forceAround} 这次新强制的区块。 */
    private static void release(net.minecraft.server.level.ServerLevel level,
                                java.util.List<net.minecraft.world.level.ChunkPos> forced) {
        forced.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
    }

    private static final int WALK_CHUNKS = 4;
    @GameTest(maxTicks = 100)
    public void keeperStandsOnTheCounterAnchorWhenTheTemplateMarksOne(GameTestHelper test) {
        var level = test.getLevel();
        var door = test.absolutePos(new BlockPos(2, 1, 0));
        var floor = BoundingBox.fromCorners(test.absolutePos(new BlockPos(0, 0, 0)), test.absolutePos(new BlockPos(4, 3, 4)));
        for (var pos : BlockPos.betweenClosed(floor.minX(), floor.minY(), floor.minZ(), floor.maxX(), floor.minY(), floor.maxZ())) {
            level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
        }
        // 镇里的铺子：柜台在屋子最里头，模板用数据结构方块标了掌柜站的那一格。
        var counter = test.absolutePos(new BlockPos(1, 1, 4));
        var house = new WildHouse("shop", floor, door, Direction.NORTH, true /* door */,
                List.of(new WildHouse.Anchor(TownShops.COUNTER, counter)));
        var post = TownShops.post(level, house).orElseThrow();
        test.assertTrue(post.equals(counter), "掌柜没站到模板标的柜台锚点：" + post + "，锚点在 " + counter);
        // 锚点那格被堵上了就在屋里就近找一格，不站进墙里。
        level.setBlockAndUpdate(counter, Blocks.OAK_PLANKS.defaultBlockState());
        var moved = TownShops.post(level, house).orElseThrow();
        test.assertTrue(!moved.equals(counter) && house.contains(moved) && moved.distManhattan(counter) <= 2,
                "锚点被堵时应当就近换一格：" + moved);
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void shippedKeepersSitInTheYinmaPostWithLinesForEveryBand(GameTestHelper test) {
        var zh = lang("zh_cn");
        var en = lang("en_us");
        var skins = new java.util.HashSet<String>();
        var calms = new java.util.HashSet<String>();
        for (var patter : MerchantKind.Patter.values()) {
            for (var group : List.of("haggle.%s.won", "haggle.%s.held", "haggle.%s.blown", "haggle.%s.barred",
                    "mood.%s.good", "mood.%s.even", "mood.%s.sour")) {
                for (int line = 1; line <= Haggling.LINES; line++) {
                    need(test, zh, en, MerchantsMod.KEY + group.formatted(patter.key) + "." + line);
                }
            }
        }
        for (var name : SHIPPED) {
            var kind = MerchantKinds.get(net.minecraft.resources.Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, name))
                    .orElseThrow(() -> new IllegalStateException("没登记 " + name));
            test.assertTrue(kind.settlement().equals(WildSettlements.YINMA_POST), name + " 不坐饮马驿站");
            test.assertTrue(!kind.wares().isEmpty() && kind.daily() > 0, name + " 没有货单");
            test.assertTrue(skins.add(kind.skin()), name + " 和别的掌柜穿同一张皮肤：" + kind.skin());
            test.assertTrue(calms.add(kind.calm()), name + " 和别的掌柜摆同一种站姿：" + kind.calm());
            var greetings = new java.util.HashSet<String>();
            for (var band : Band.values()) {
                String key = kind.key() + "greet." + band.key;
                need(test, zh, en, key);
                test.assertTrue(greetings.add(zh.get(key).getAsString()), name + " 两个品德段说同一句招呼：" + key);
            }
            for (var suffix : List.of("name", "broke", "cannot", "change", "full", "poor", "leave")) {
                need(test, zh, en, kind.key() + suffix);
            }
            for (var remark : kind.remarks()) {
                needLines(test, zh, en, kind, remark.group());
            }
            if (!kind.remarks().isEmpty()) {
                needLines(test, zh, en, kind, MerchantKind.Remark.PLAIN);
            }
            if (kind.buys().stream().anyMatch(MerchantKind.Want::refused)) {
                need(test, zh, en, kind.key() + "refuse");
            }
            if (kind.buys().stream().anyMatch(want -> !want.refused() && want.daily() != MerchantKind.Want.UNLIMITED)) {
                need(test, zh, en, kind.key() + "enough");
            }
            kind.secondhand().ifPresent(rules -> {
                need(test, zh, en, kind.key() + "beyond");
                need(test, zh, en, kind.key() + "worn." + MerchantKind.Remark.PLAIN);
                rules.groups().forEach(entry -> need(test, zh, en, kind.key() + "worn." + entry.group()));
            });
            test.assertTrue(!ShopGoods.today(kind, java.util.UUID.randomUUID(), 0).isEmpty(), name + " 今天一样货也摆不出");
        }
        test.succeed();
    }

    private static void needLines(GameTestHelper test, com.google.gson.JsonObject zh, com.google.gson.JsonObject en,
                                  MerchantKind kind, String group) {
        for (int line = 1; line <= MerchantKind.Remark.LINES; line++) {
            need(test, zh, en, kind.key() + "remark." + group + "." + line);
        }
    }

    @GameTest
    public void theSmithSpeaksOfEachWareByItsKind(GameTestHelper test) {
        var smith = MerchantKinds.get(net.minecraft.resources.Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID,
                "weaponsmith")).orElseThrow();
        var kinds = java.util.Map.of("minecraft:wooden_sword", "wood", "meridian_story:white_wax_staff", "wood",
                "minecraft:arrow", "arrow", "minecraft:bow", "bow", "bs3d_gear:pi_jia_shen", "armour",
                "minecraft:mace", "blunt", "minecraft:iron_sword", "edged", "meridian_story:ferry_upper_scroll", "plain");
        kinds.forEach((id, group) -> {
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getOptional(net.minecraft.resources.Identifier.parse(id)).orElseThrow();
            var said = smith.remark(new net.minecraft.world.item.ItemStack(item));
            test.assertTrue(said.equals(java.util.Optional.of(group)), id + " 该用 " + group + " 那组话，用了 " + said);
        });
        // 没备话的掌柜点什么都不说。
        var books = MerchantKinds.get(net.minecraft.resources.Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID,
                "bookseller")).orElseThrow();
        test.assertTrue(books.remark(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BOOK)).isEmpty(),
                "书铺没备话却开了口");
        test.succeed();
    }

    // ---- 逐人（任务书 V012-G 三）：正式登记的每类掌柜挨打先求饶，再打就跑；不当面现身由上面走来、盯柜台两条管 ----

    /** 挨打以后几刻内要进入反应。 */
    private static final int REACT_TICKS = 40;
    private static final java.util.Map<java.util.UUID, List<HumanoidReactions.Phase>> PHASES =
            new java.util.concurrent.ConcurrentHashMap<>();

    static {
        HumanoidReactions.CHANGED.register((mob, phase, attacker) -> PHASES.computeIfAbsent(mob.getUUID(),
                id -> java.util.Collections.synchronizedList(new java.util.ArrayList<>())).add(phase));
    }

    @GameTest(maxTicks = 600)
    public void castApothecaryBegsThenFleesWhenStruck(GameTestHelper test) {
        struck(test, "apothecary");
    }

    @GameTest(maxTicks = 600)
    public void castWeaponsmithBegsThenFleesWhenStruck(GameTestHelper test) {
        struck(test, "weaponsmith");
    }

    @GameTest(maxTicks = 600)
    public void castBooksellerBegsThenFleesWhenStruck(GameTestHelper test) {
        struck(test, "bookseller");
    }

    private static void struck(GameTestHelper test, String name) {
        var shop = new ShopFixture(test, net.minecraft.resources.Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, name), 0);
        var keeper = shop.keeper;
        test.assertTrue(HumanoidReactions.profileOf(keeper).equals(HumanoidReactions.profile(TownShops.REACTION)),
                name + " 掌柜挂的反应不对：" + HumanoidReactions.profileOf(keeper));
        strike(test, shop, keeper, name);
    }

    /**
     * 闹事的人挥一拳：另放一个不动脑子的僵尸当打人的。夹具里的客人没有 body_view 通道，身体一上来就被暂停，
     * 记在他名下的伤害都会被人体宿主以 BODY_PAUSED 拦下；掌柜的反应认的是「活物打了我」，换个打人的不改测的东西。
     */
    private static void punch(GameTestHelper test, net.minecraft.world.entity.Mob keeper,
                              net.minecraft.world.entity.LivingEntity rowdy) {
        var level = (net.minecraft.server.level.ServerLevel) keeper.level();
        keeper.invulnerableTime = 0;
        keeper.hurtServer(level, level.damageSources().mobAttack(rowdy), 1);
    }

    private static net.minecraft.world.entity.LivingEntity rowdy(GameTestHelper test) {
        var rowdy = test.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.ZOMBIE, new BlockPos(2, 1, 2));
        rowdy.setInvulnerable(true);
        return rowdy;
    }

    private static void strike(GameTestHelper test, ShopFixture shop, net.minecraft.world.entity.Mob keeper,
                               String name) {
        var rowdy = rowdy(test);
        punch(test, keeper, rowdy);
        test.runAfterDelay(REACT_TICKS, () -> {
            test.assertTrue(phases(keeper).contains(HumanoidReactions.Phase.PLEADING),
                    name + " 掌柜挨打没求饶：" + phases(keeper));
            int before = phases(keeper).size();
            punch(test, keeper, rowdy);
            test.runAfterDelay(REACT_TICKS, () -> {
                var after = phases(keeper);
                test.assertTrue(after.subList(Math.min(before, after.size()), after.size())
                        .contains(HumanoidReactions.Phase.FLEEING), name + " 掌柜求过饶再挨打没跑：" + after);
                test.assertTrue(keeper.isAlive(), name + " 掌柜被打死了（照旧伤不着）");
                keeper.discard();
                shop.close();
                test.succeed();
            });
        });
    }

    private static List<HumanoidReactions.Phase> phases(net.minecraft.world.entity.Mob mob) {
        return List.copyOf(PHASES.getOrDefault(mob.getUUID(), List.of()));
    }

    private static void need(GameTestHelper test, JsonObject zh, JsonObject en, String key) {
        test.assertTrue(zh.has(key) && en.has(key), "缺台词 " + key);
    }

    private static JsonObject lang(String name) {
        var path = "/assets/" + MerchantsMod.MOD_ID + "/lang/" + name + ".json";
        try (var stream = ShopSeatGameTest.class.getResourceAsStream(path)) {
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException | NullPointerException missing) {
            throw new IllegalStateException("读不到语言文件 " + path, missing);
        }
    }

    // ---- orch 12-18 05:10：身体暂停中的玩家出手（握手没完、body_view 迟到那几刻）不许抛到伤害事件外，伤害照常结算 ----

    /** 夹具里的客人没有 body_view 通道，进服后第一次身体更新就被暂停；等它停稳再出手。 */
    private static final int PAUSE_SETTLE = 40;

    @GameTest(maxTicks = 200)
    public void pausedBodyPlayerPunchesVillagerWithoutThrowing(GameTestHelper test) {
        var shop = new ShopFixture(test, ShopFixture.NEUTRAL, 0);
        var villager = test.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.VILLAGER, new BlockPos(2, 1, 2));
        test.runAfterDelay(PAUSE_SETTLE, () -> {
            var level = (net.minecraft.server.level.ServerLevel) villager.level();
            float before = villager.getHealth();
            villager.invulnerableTime = 0;
            try {
                villager.hurtServer(level, level.damageSources().playerAttack(shop.player), 2);
            } catch (RuntimeException thrown) {
                // 抛出来就把出处写进失败行，orch 拿去派给出处那个仓。
                var where = java.util.Arrays.stream(thrown.getStackTrace())
                        .filter(frame -> frame.getClassName().startsWith("dev.kizuna")).limit(6)
                        .map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber())
                        .toList();
                shop.close();
                test.fail("身体暂停的玩家打村民抛出了伤害事件：" + thrown + " 出处 " + where);
                return;
            }
            test.assertTrue(villager.getHealth() < before,
                    "身体暂停的玩家打村民没结算伤害：" + before + " -> " + villager.getHealth());
            villager.discard();
            shop.close();
            test.succeed();
        });
    }
    /** 三家店接替的新掌柜各有一张自己的皮肤：登记了、贴图是 64×64、互不相同，也不是原掌柜或群演的脸。 */
    @GameTest
    public void everyShopHasItsOwnSuccessorFace(GameTestHelper test) throws java.io.IOException {
        var seen = new java.util.HashSet<Integer>();
        for (String shop : List.of("apothecary", "bookseller", "weaponsmith")) {
            var kind = MerchantKinds.get(net.minecraft.resources.Identifier.fromNamespaceAndPath("meridian_merchants", shop))
                    .orElseThrow();
            String skin = Successors.skin(kind).orElseThrow(() -> new AssertionError(shop + " 的新掌柜没有皮肤"));
            test.assertTrue(!StorySkins.CHARACTERS.contains(skin), shop + " 的新掌柜穿了剧情人物的脸：" + skin);
            var texture = StorySkins.texture(skin);
            try (var in = Successors.class.getResourceAsStream("/assets/" + texture.getNamespace() + "/" + texture.getPath())) {
                test.assertTrue(in != null, shop + " 的新掌柜没有贴图 " + texture);
                var image = javax.imageio.ImageIO.read(in);
                test.assertTrue(image.getWidth() == 64 && image.getHeight() == 64, skin + " 不是 64×64");
                test.assertTrue(seen.add(java.util.Arrays.hashCode(image.getRGB(0, 0, 64, 64, null, 0, 64))),
                        skin + " 和别家的新掌柜是同一张图");
            }
            var keeper = test.spawn(net.minecraft.world.entity.EntityTypes.WANDERING_TRADER, 1, 1, 1);
            keeper.addTag(TownShops.SUCCESSOR);
            TownShops.dress(keeper, kind);
            test.assertTrue(skin.equals(keeper.getAttached(StorySkins.SKIN)),
                    shop + " 的新掌柜穿的是 " + keeper.getAttached(StorySkins.SKIN));
            var old = test.spawn(net.minecraft.world.entity.EntityTypes.WANDERING_TRADER, 1, 1, 1);
            old.addTag(TownShops.SUCCESSOR);
            StorySkins.dress(old, "woodcutter");
            TownShops.dress(old, kind);
            test.assertTrue("woodcutter".equals(old.getAttached(StorySkins.SKIN)), "旧档里的新掌柜换了脸");
        }
        test.succeed();
    }

    /**
     * 用户 12-18：掌柜能打死。死了店当天关门、3 天后来新掌柜（新身份、新名字，测试店没有自己的接替皮肤，穿群演池里的一张脸）；
     * 货和钱都不掉；同聚落别的掌柜对凶手冷一档，3 天后恢复。
     */
    @GameTest(maxTicks = 100)
    public void slainKeeperClosesTheShopThenANewFaceComesAndNeighboursStayWary(GameTestHelper test) {
        long clock = test.getLevel().getOverworldClockTime();
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var level = f.level;
            var shops = TownShops.get(level);
            var post = test.absolutePos(new BlockPos(1, 1, 1));
            var beside = test.absolutePos(new BlockPos(4, 1, 1));
            level.setBlockAndUpdate(beside.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(beside, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(beside.above(), Blocks.AIR.defaultBlockState());
            var neighbourKind = MerchantKinds.get(ShopFixture.UPRIGHT).orElseThrow();
            var neighbour = shops.seat(level, f.settlement, beside, 0, neighbourKind).orElseThrow();
            var calm = ShopCounter.judge(f.player, neighbourKind, neighbour);
            var first = f.keeper.getUUID();
            var where = f.keeper.position();
            f.keeper.invulnerableTime = 0;
            f.keeper.hurtServer(level, level.damageSources().playerAttack(f.player), 10_000F);
            test.assertTrue(!f.keeper.isAlive(), "掌柜挨了致命一下还活着");
            var dropped = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(where, where).inflate(4)).stream().map(item -> item.getItem()).toList();
            test.assertTrue(dropped.isEmpty(), "掌柜死了掉了东西：" + dropped);
            test.assertTrue(shops.seat(level, f.settlement, post, 0, f.kind).isEmpty(), "掌柜死了当天店还开着");
            var chilled = ShopCounter.judge(f.player, neighbourKind, neighbour);
            test.assertTrue(chilled.tone().ordinal() == calm.tone().ordinal() + 1
                    && (!chilled.serves() || chilled.permille() > calm.permille()),
                    "同聚落的掌柜没对凶手冷一档：" + calm + " → " + chilled);
            test.setTime(clock + TownShops.VACANT - TownShops.DAY);
            test.assertTrue(shops.seat(level, f.settlement, post, 0, f.kind).isEmpty(), "没满 3 天就来了新掌柜");
            test.setTime(clock + TownShops.VACANT + 1);
            var next = shops.seat(level, f.settlement, post, 0, f.kind).orElseThrow(() ->
                    new AssertionError("满 3 天没来新掌柜"));
            test.assertTrue(!next.getUUID().equals(first) && next.entityTags().contains(TownShops.SUCCESSOR),
                    "来的不是新掌柜");
            test.assertTrue(!f.kind.skin().equals(next.getAttached(StorySkins.SKIN)),
                    "新掌柜穿了原掌柜的脸：" + next.getAttached(StorySkins.SKIN));
            test.assertTrue("男".equals(StorySkins.sexOf(next.getAttached(StorySkins.SKIN))),
                    "店里的话是「他」，新掌柜的脸对不上：" + next.getAttached(StorySkins.SKIN));
            var name = next.getCustomName().getContents();
            test.assertTrue(name instanceof net.minecraft.network.chat.contents.TranslatableContents t
                    && t.getKey().equals(f.kind.key() + "successor.name"), "新掌柜没换名字：" + name);
            var thawed = ShopCounter.judge(f.player, neighbourKind, neighbour);
            test.assertTrue(thawed.tone() == calm.tone(), "过了 3 天同聚落的掌柜还冷着：" + thawed);
            next.discard();
            neighbour.discard();
        } finally {
            test.setTime(clock);
        }
        test.succeed();
    }

    /** 新掌柜头一回见到杀了前任的人提一句，只提一回；没杀过人的听不到。 */
    @GameTest(maxTicks = 100)
    public void theSuccessorMentionsWhoKilledTheLastKeeper(GameTestHelper test) {
        long clock = test.getLevel().getOverworldClockTime();
        try (var f = new ShopFixture(test, ShopFixture.NEUTRAL, 0)) {
            var level = f.level;
            var shops = TownShops.get(level);
            var post = f.keeper.blockPosition();
            var dead = f.keeper.getUUID();
            String line = f.kind.key() + "successor.predecessor";
            shops.slain(level, f.keeper, java.util.Optional.empty());
            f.keeper.discard();
            test.setTime(clock + TownShops.VACANT + 1);
            var next = shops.seat(level, f.settlement, post, 0, f.kind).orElseThrow();
            f.counter().greet(f.player, next);
            test.assertFalse(f.keys().contains(line), "不是他杀的也提");
            Timeline.record(level.getServer(), Report.of("story/" + f.player.getUUID() + "/town_keeper/" + dead + "/slain_keeper",
                    ShopCounter.KEEPER_KILLED, f.player.getStringUUID(), dead.toString(), Timeline.place(level, post, "")));
            f.counter().greet(f.player, next);
            f.counter().visit(f.player, next);
            test.assertTrue(f.keys().stream().filter(line::equals).count() == 1, "该提恰好一回：" + f.keys());
            next.discard();
        } finally {
            test.setTime(clock);
        }
        test.succeed();
    }
}
