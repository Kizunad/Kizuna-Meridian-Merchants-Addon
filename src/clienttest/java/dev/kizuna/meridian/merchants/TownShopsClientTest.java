package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.client.TradeHands;
import dev.kizuna.meridian.wildhouses.api.WildSettlement;
import dev.kizuna.meridian.wildhouses.api.WildSettlements;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 实拍：固定种子建一个普通世界，原版定位找最近的饮马驿站，飞过去等它按正式世界生成落地、登记，人走进去，三位掌柜由巡视请进各自的屋。
 * （在出生点 /place 常因地形不认起点而失败，所以改走自然生成。）
 * 先不搭话，退开一点给三位各拍一张站姿（平和待机：背手、拢袖、抱臂，不该有拳架）。
 * 再依次走到三位柜台前：右键开交易界面拍一张，买下一件拍一张。最后把品德换成邪极，再去正派的药铺，拍被拒的那一句。
 */
public final class TownShopsClientTest implements FabricClientGameTest {
    private static final List<String> KEEPERS = List.of("apothecary", "weaponsmith", "bookseller");
    static final long SEED = 20261129L;
    private static final int SEARCH_CHUNKS = 160;
    private static final int REGISTER_TIMEOUT = 2400;
    private static final int LOCATE_HEIGHT = 160;
    private static final int SEAT_TIMEOUT = 600;
    private static final int SETTLE = 20;
    /**
     * 每次到柜前身上带的铜钱，够买三家最贵的那件（书铺 800 文）还有余。
     * 口袋附属只留快捷栏加一排共 18 格，超出的格子会被整理掉在地上；
     * 960 文按一组 64 占 15 格，剩下 3 格放买到的货和找零。
     */
    private static final int PURSE = 960;
    private static final double FRONT = 1.6;
    /** 找柜前站位时，每次从掌柜正面偏开多少度，最多偏到他背后。 */
    private static final int TURN_STEP = 15;
    private static final int HALF_TURN = 180;
    /** 拍站姿时最多退到柜前多远，从头到脚进得了画面。屋子小就退到撞墙、出门前为止。 */
    private static final double STAND_BACK = 2.6;
    /** 往后退找机位时每步多远。 */
    private static final double STAND_STEP = 0.1;
    /** 拍站姿时对准掌柜身上多高（离脚底），让胸口两臂落在画面正中。 */
    private static final double CHEST = 1.0;
    private static final int RUTHLESS = -90;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!WaresRecording.TAKE.isEmpty() || !SmithRecording.TAKE.isEmpty()) {
            return;
        }
        try (var world = context.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(SEED))).create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            var found = reach(context, world);
            StringBuilder report = new StringBuilder(found.id() + "\n");
            for (var name : KEEPERS) {
                stand(context, world, found, name);
            }
            for (var name : KEEPERS) {
                report.append(visit(context, world, found, name, true /* buy */));
            }
            ShopCounter.morality = player -> RUTHLESS;
            report.append(visit(context, world, found, "apothecary", false /* buy */));
            Files.writeString(Path.of("town-shops.txt"), report.toString());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** 飞到最近的饮马驿站，等它落地登记、三位掌柜都坐进各自的屋；玩家停在驿站中央。 */
    static WildSettlement reach(ClientGameTestContext context, TestSingleplayerContext world) {
        var host = world.getServer();
        host.runCommand("gamerule spawn_monsters false");
        host.runCommand("time set noon");
        host.runCommand("weather clear");
        BlockPos start = host.computeOnServer(TownShopsClientTest::locatePost)
                .orElseThrow(() -> new AssertionError("出生点 " + SEARCH_CHUNKS + " 区块内没有饮马驿站"));
        // 先飞到起点上空，让周围区块生成落地；登记在落地时写入。
        host.runCommand("tp @a " + start.getX() + " " + LOCATE_HEIGHT + " " + start.getZ());
        WildSettlement post = null;
        for (int tick = 0; tick < REGISTER_TIMEOUT && post == null; tick++) {
            post = host.computeOnServer(server -> WildSettlements.nearest(server.overworld(), start,
                    WildSettlements.YINMA_POST)).orElse(null);
            context.waitTick();
        }
        if (post == null) {
            throw new AssertionError("饮马驿站在 " + start.toShortString() + " 定位到了，" + REGISTER_TIMEOUT + " 刻内没有登记");
        }
        var center = post.center();
        host.runCommand("tp @a " + center.getX() + " " + (center.getY() + 1) + " " + center.getZ());
        var found = post;
        boolean seated = false;
        for (int tick = 0; tick < SEAT_TIMEOUT && !seated; tick++) {
            seated = host.computeOnServer(server -> keepers(server, found).size() == KEEPERS.size());
            context.waitTick();
        }
        if (!seated) {
            throw new AssertionError("三位掌柜没都坐下：" + host.computeOnServer(server -> keepers(server, found).size()));
        }
        return found;
    }

    /** 原版定位（和 /locate structure 同一套），返回最近一座饮马驿站起点区块的定位点。 */
    static Optional<BlockPos> locatePost(MinecraftServer server) {
        var level = server.overworld();
        var structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).get(WildSettlements.YINMA_POST)
                .orElseThrow();
        BlockPos spawn = level.getRespawnData().globalPos().pos();
        var found = level.getChunkSource().getGenerator().findNearestMapStructure(level, HolderSet.direct(structure), spawn,
                SEARCH_CHUNKS, false);
        return found == null ? Optional.empty() : Optional.of(found.getFirst());
    }

    /** 走到这位掌柜柜台前，真按右键：buy 为真时交易界面该打开，拍一张，买一件付得起的再拍一张；否则界面不该开，只拍他那一句。 */
    private static String visit(ClientGameTestContext context, TestSingleplayerContext world, WildSettlement post,
                                String name, boolean buy) {
        var host = world.getServer();
        var hands = new TradeHands(context);
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false /* clearSentMessageHistory */));
        var id = host.computeOnServer(server -> {
            var keeper = keeper(server, post, name);
            var player = server.getPlayerList().getPlayers().getFirst();
            player.setGameMode(GameType.SURVIVAL);
            purse(player);
            var spot = counterSpot(player, keeper);
            face(player, keeper, spot, keeper.getEyeHeight());
            return keeper.getUUID();
        });
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        hands.use(id);
        if (!buy) {
            context.waitTicks(SETTLE);
            if (hands.open()) {
                throw new AssertionError(name + " 不做生意却开了交易界面");
            }
            context.takeScreenshot(name + "-refused");
            return name + " 不做\n";
        }
        hands.settle();
        for (var row : hands.rows()) {
            hands.pick(other -> other.id().equals(row.id()));
            if (hands.quoted()) {
                break;
            }
        }
        context.waitTicks(SETTLE);
        context.takeScreenshot(name + "-window");
        if (!hands.quoted()) {
            throw new AssertionError(name + " 的货一样也买不起");
        }
        hands.deal("purchase");
        context.waitTicks(SETTLE);
        context.takeScreenshot(name + "-bought");
        int rows = hands.rows().size();
        hands.close();
        return name + " 摆了 " + rows + " 样，买成一件\n";
    }

    /**
     * 不搭话，从柜前 FRONT 往后退，退到 STAND_BACK 或者再退就撞墙、视线被挡为止，对着掌柜胸口拍一张。
     * 人走近时掌柜会自己招呼一句，所以等站定以后再清一次聊天栏，画面里没有对话框挡身子。
     */
    private static void stand(ClientGameTestContext context, TestSingleplayerContext world, WildSettlement post,
                              String name) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false /* clearSentMessageHistory */));
        world.getServer().runOnServer(server -> {
            var keeper = keeper(server, post, name);
            var player = server.getPlayerList().getPlayers().getFirst();
            player.getInventory().clearContent();
            var look = Vec3.directionFromRotation(0, keeper.getYRot());
            face(player, keeper, keeper.position().add(look.scale(standBack(player, keeper))), CHEST);
        });
        context.waitTicks(SETTLE);
        world.getConnection().waitForChunksRender();
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false /* clearSentMessageHistory */));
        context.waitTick();
        context.takeScreenshot(name + "-stand");
    }

    /** 从 FRONT 起往后退，人站得下、眼睛看得见掌柜胸口的最远一处，不超过 STAND_BACK。 */
    private static double standBack(ServerPlayer player, Mob keeper) {
        var level = keeper.level();
        var look = Vec3.directionFromRotation(0, keeper.getYRot());
        var chest = keeper.position().add(0, CHEST, 0);
        double best = FRONT;
        for (double distance = FRONT + STAND_STEP; distance <= STAND_BACK; distance += STAND_STEP) {
            var spot = keeper.position().add(look.scale(distance));
            var eyes = spot.add(0, player.getEyeHeight(), 0);
            boolean room = level.noCollision(player, player.getDimensions(player.getPose()).makeBoundingBox(spot));
            boolean sight = level.clip(new ClipContext(eyes, chest, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                    keeper)).getType() == HitResult.Type.MISS;
            if (!room || !sight) {
                break;
            }
            best = distance;
        }
        return best;
    }

    static List<Mob> keepers(MinecraftServer server, WildSettlement post) {
        var box = AABB.of(post.bounds()).inflate(2);
        return server.overworld().getEntitiesOfClass(Mob.class, box,
                mob -> mob.entityTags().contains(TownShops.KEEPER));
    }

    static Mob keeper(MinecraftServer server, WildSettlement post, String name) {
        var id = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, name);
        Optional<Mob> found = keepers(server, post).stream()
                .filter(mob -> TownShops.kind(mob).map(kind -> kind.id().equals(id)).orElse(false)).findFirst();
        return found.orElseThrow(() -> new AssertionError("没坐下的掌柜：" + name));
    }

    /**
     * 离掌柜 FRONT 格、人站得下、两边眼睛对得上的一处。掌柜会跟着客人转身，他眼下朝着的那边可能是柜台或墙，
     * 所以从他正面起向两边一点点偏开找。
     */
    static Vec3 counterSpot(ServerPlayer player, Mob keeper) {
        var level = keeper.level();
        for (int turn = 0; turn <= HALF_TURN; turn += TURN_STEP) {
            for (int side : new int[] {turn, -turn}) {
                var spot = keeper.position().add(Vec3.directionFromRotation(0, keeper.getYRot() + side).scale(FRONT));
                var eyes = spot.add(0, player.getEyeHeight(), 0);
                boolean room = level.noCollision(player, player.getDimensions(player.getPose()).makeBoundingBox(spot));
                boolean sight = level.clip(new ClipContext(eyes, keeper.getEyePosition(), ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.MISS;
                if (room && sight) {
                    return spot;
                }
            }
        }
        throw new AssertionError("掌柜四周没有站得下又看得见他的地方：" + keeper.position());
    }

    /** 站到 spot，转过来看掌柜离脚底 height 高的地方。 */
    private static void face(ServerPlayer player, Mob keeper, Vec3 spot, double height) {
        var eyes = keeper.position().add(0, height, 0).subtract(spot.add(0, player.getEyeHeight(), 0));
        float yaw = (float) (Mth.atan2(eyes.z, eyes.x) * Mth.RAD_TO_DEG) - 90;
        float pitch = (float) -(Mth.atan2(eyes.y, eyes.horizontalDistance()) * Mth.RAD_TO_DEG);
        player.teleportTo(player.level(), spot.x, spot.y, spot.z, java.util.Set.of(), yaw, pitch,
                true /* setCamera */);
    }

    private static void purse(ServerPlayer player) {
        var cash = BuiltInRegistries.ITEM.getOptional(ShopGoods.COPPER_CASH).orElseThrow();
        var inventory = player.getInventory();
        inventory.clearContent();
        // 按铜钱自己的一组上限拆开放，塞超了的格子会被挤到地上，结账也腾不出地方找零。
        var rest = new ItemStack(cash, PURSE);
        for (int slot = 0; !rest.isEmpty(); slot++) {
            inventory.setItem(slot, rest.split(rest.getMaxStackSize()));
        }
    }
}
