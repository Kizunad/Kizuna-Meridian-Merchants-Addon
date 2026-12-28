package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.client.TradeHands;
import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.human.server.HumanWhetstoneRules;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;

/**
 * 实拍：真驿站的铁匠磨一把钝剑（whet）、回一次炉（reforge）。人在柜前把剑交出去，他一起身镜头就先到砧边等着，
 * 一直拍到还剑回柜。去砧边以后和谁都不相撞，免得挡住他的路；不能换成旁观，旁观的不算有人看着，铁匠会直接到砧前。
 * 每刻一帧，存在运行目录旁的 smith-frames/段名/，回来再合成 mp4。每段另写一份 smith-frames/段名.txt，记每个阶段从第几帧起。
 */
public final class SmithRecording implements FabricClientGameTest {
    /** 要录的段，逗号隔开；空着就不录。 */
    static final String TAKE = System.getProperty("meridian.merchants.smithTake", "");
    private static final Path FRAMES = Path.of("../smith-frames");
    private static final String SMITH = "weaponsmith";
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int FOV = 60;
    private static final int SETTLE = 40;
    private static final int PURSE = 320;
    private static final int WORN = 200;
    private static final double CHEST = 1.0;
    private static final String CREW = "smith_film";
    /** 一段最多录这么多刻，再长就是卡住了。 */
    private static final int LIMIT = 2400;
    /** 机位离砧前那格的远近，由近到远挑；都在当面交还的六格以内。 */
    private static final double NEAR = 2.2;
    private static final double FAR = 4.4;
    private static final int ANGLES = 24;

    private ClientGameTestContext context;
    private TestServerContext host;
    private TradeHands hands;

    @Override
    public void runTest(ClientGameTestContext test) {
        if (TAKE.isEmpty()) {
            return;
        }
        context = test;
        hands = new TradeHands(test);
        try (var world = test.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(TownShopsClientTest.SEED))).create()) {
            world.getConnection().waitForChunksRender();
            host = world.getServer();
            var post = TownShopsClientTest.reach(test, world);
            test.runOnClient(client -> client.options.fov().set(FOV));
            for (var take : Arrays.asList(TAKE.split(","))) {
                film(take, server -> TownShopsClientTest.keeper(server, post, SMITH));
                world.getConnection().waitForChunksRender();
            }
            Files.writeString(Path.of("../smith-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private interface Finder {
        Mob in(MinecraftServer server);
    }

    private void film(String take, Finder smith) throws IOException {
        var folder = FRAMES.resolve(take);
        Files.createDirectories(folder);
        host.runOnServer(server -> {
            var player = player(server);
            var keeper = smith.in(server);
            player.setGameMode(GameType.SURVIVAL);
            pack(player, blade(take.equals("reforge")));
            solid(player, true);
            stand(player, TownShopsClientTest.counterSpot(player, keeper), keeper.position().add(0, CHEST, 0));
        });
        context.waitTicks(SETTLE);
        // 和玩家一样：右键他开交易界面，再点上方的磨刀按钮。
        hands.use(host.computeOnServer(server -> smith.in(server).getUUID()));
        hands.settle();
        hands.serve(ShopCounter.service(ShopCounter.WHET).toString());
        context.waitTicks(SETTLE);
        host.runOnServer(server -> {
            MerchantsMod.COUNTER.press(player(server), ShopCounter.ENTRUST);
            if (!MerchantsMod.BENCH.busy(smith.in(server))) {
                throw new AssertionError("铁匠没接活：" + take);
            }
        });
        var notes = new StringBuilder();
        String last = "";
        int frame = 0;
        while (frame < LIMIT) {
            String phase = host.computeOnServer(server -> MerchantsMod.BENCH.phase(smith.in(server))
                    .map(Enum::name).orElse("DONE"));
            if (!phase.equals(last)) {
                last = phase;
                String where = host.computeOnServer(server -> smith.in(server).blockPosition().toShortString());
                notes.append(frame).append(' ').append(phase).append(" 铁匠在 ").append(where).append('\n');
                if (phase.equals(SmithBench.Phase.GOING.name())) {
                    String place = host.computeOnServer(server -> watch(server, smith.in(server)));
                    notes.append(place).append('\n');
                }
            }
            if (phase.equals("DONE")) {
                break;
            }
            var file = folder.resolve("%05d.png".formatted(frame++));
            context.runOnClient(client -> ClientFrames.capture(client, file, WIDTH, HEIGHT));
            context.waitTick();
        }
        Files.writeString(FRAMES.resolve(take + ".txt"), notes);
        if (!last.equals("DONE")) {
            throw new AssertionError(take + " 录了 " + LIMIT + " 刻还没收工，停在 " + last);
        }
        boolean back = host.computeOnServer(server -> player(server).getInventory()
                .contains(stack -> stack.is(Items.IRON_SWORD) && stack.getDamageValue() < WORN));
        if (!back) {
            throw new AssertionError(take + " 收工了，剑没修好还回来");
        }
    }

    /** 铁匠起身以后，镜头到砧边最近的、站得下又看得见他胸口的地方。返回机位说明；附近没有铁砧就留在原地。 */
    private static String watch(MinecraftServer server, Mob keeper) {
        var level = server.overworld();
        var bench = TownShops.get(level).shop(keeper.getUUID()).flatMap(shop -> SmithBench.bench(level, shop.post()));
        if (bench.isEmpty()) {
            return "这家没有用得上的铁砧，就地干活";
        }
        var player = player(server);
        var spot = Vec3.atBottomCenterOf(bench.get().spot());
        var anvil = Vec3.atBottomCenterOf(bench.get().anvil());
        var side = anvil.subtract(spot).normalize();
        // 对着铁匠和砧之间，侧面最看得清手上的活：和他朝向越接近垂直越好。
        var aim = spot.add(anvil).scale(0.5).add(0, CHEST, 0);
        Vec3 best = null;
        double score = Double.MAX_VALUE;
        for (double distance = NEAR; distance <= FAR; distance += 0.4) {
            for (int turn = 0; turn < ANGLES; turn++) {
                var way = Vec3.directionFromRotation(0, 360f * turn / ANGLES);
                var at = spot.add(way.scale(distance));
                double cost = Math.abs(way.dot(side) - 0.3) * 2 + Math.abs(distance - 3);
                if (cost < score && clear(player, at, aim) && clear(player, at, spot.add(0, 1.6, 0))) {
                    best = at;
                    score = cost;
                }
            }
        }
        if (best == null) {
            return "砧在 " + bench.get().anvil().toShortString() + "，周围没有看得见的机位，留在柜前";
        }
        solid(player, false);
        stand(player, best, aim);
        return "砧在 " + bench.get().anvil().toShortString() + "，机位 " + BlockPos.containing(best).toShortString();
    }

    /** 拍摄的人撞不撞人。 */
    private static void solid(ServerPlayer player, boolean solid) {
        var board = player.level().getScoreboard();
        var team = board.getPlayerTeam(CREW);
        if (team == null) {
            team = board.addPlayerTeam(CREW);
            team.setCollisionRule(Team.CollisionRule.NEVER);
        }
        if (solid) {
            board.removePlayerFromTeam(player.getScoreboardName());
        } else {
            board.addPlayerToTeam(player.getScoreboardName(), team);
        }
    }

    private static boolean clear(ServerPlayer player, Vec3 at, Vec3 target) {
        var level = player.level();
        var box = player.getDimensions(player.getPose()).makeBoundingBox(at);
        var eyes = at.add(0, player.getEyeHeight(), 0);
        return TownShops.standable(level, BlockPos.containing(at)) && level.noCollision(player, box)
                && level.clip(new ClipContext(eyes, target, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
                        .getType() == HitResult.Type.MISS;
    }

    private static void stand(ServerPlayer player, Vec3 at, Vec3 target) {
        var way = target.subtract(at.add(0, player.getEyeHeight(), 0));
        float yaw = (float) (Mth.atan2(way.z, way.x) * Mth.RAD_TO_DEG) - 90;
        float pitch = (float) -(Mth.atan2(way.y, way.horizontalDistance()) * Mth.RAD_TO_DEG);
        player.teleportTo(player.level(), at.x, at.y, at.z, Set.of(), yaw, pitch, true /* setCamera */);
    }

    private static ItemStack blade(boolean spent) {
        var blade = new ItemStack(Items.IRON_SWORD);
        blade.setDamageValue(WORN);
        if (spent) {
            int count = 0;
            while (!HumanWhetstoneRules.configured().exhausted(count)) {
                count++;
            }
            blade.set(HumanWhetstone.SHARPENED, count);
        }
        return blade;
    }

    private static void pack(ServerPlayer player, ItemStack blade) {
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.setSelectedSlot(0);
        inventory.setItem(0, blade);
        var rest = new ItemStack(BuiltInRegistries.ITEM.getOptional(ShopGoods.COPPER_CASH).orElseThrow(), PURSE);
        for (int slot = 1; !rest.isEmpty(); slot++) {
            inventory.setItem(slot, rest.split(rest.getMaxStackSize()));
        }
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
