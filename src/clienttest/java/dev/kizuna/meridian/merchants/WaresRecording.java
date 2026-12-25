package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.wildhouses.api.WildSettlement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * 实拍：到真驿站的铁匠柜前，买一件（buy=物品）或定打一件、过几天来取（order=登记名）。段名写成 buy:meridian_forge:dingda_saber
 * 这样，逗号隔开。买的那件今天没摆就一天天往后翻，直到摆出来。每刻一帧，存在运行目录旁的 wares-frames/序号/，
 * 一直拍到东西在手里；没到手就算没过。
 */
public final class WaresRecording implements FabricClientGameTest {
    /** 要录的段；空着就不录。 */
    static final String TAKE = System.getProperty("meridian.merchants.waresTake", "");
    private static final Path FRAMES = Path.of("../wares-frames");
    private static final String SMITH = "weaponsmith";
    private static final int WIDTH = 960;
    private static final int HEIGHT = 540;
    private static final int FOV = 60;
    private static final int SETTLE = 40;
    /** 每按一下按钮后停多久，看得清他说的话。 */
    private static final int READ = 30;
    /** 身上只有十八格：买东西带满钱，定打少带些，给料腾地方。 */
    private static final int PURSE = 960;
    private static final int WAGES = 320;
    private static final int MOST_DAYS = 60;
    private static final double FRONT = 1.6;
    private static final int LISTED = 40;

    private ClientGameTestContext context;
    private TestServerContext host;
    private WildSettlement post;
    private Path folder;
    private int frame;

    @Override
    public void runTest(ClientGameTestContext test) {
        if (TAKE.isEmpty()) {
            return;
        }
        context = test;
        try (var world = test.worldBuilder().setUseConsistentSettings(false)
                .adjustSettings(settings -> settings.setSeed(Long.toString(TownShopsClientTest.SEED))).create()) {
            world.getConnection().waitForChunksRender();
            host = world.getServer();
            post = TownShopsClientTest.reach(test, world);
            test.runOnClient(client -> client.options.fov().set(FOV));
            int index = 0;
            for (var take : Arrays.asList(TAKE.split(","))) {
                folder = FRAMES.resolve(Integer.toString(++index));
                Files.createDirectories(folder);
                try (var old = Files.list(folder)) {
                    for (var file : old.toList()) {
                        Files.delete(file);
                    }
                }
                frame = 0;
                var id = Identifier.parse(take.substring(take.indexOf(':') + 1));
                if (take.startsWith("buy:")) {
                    buy(BuiltInRegistries.ITEM.getOptional(id).orElseThrow(() -> new AssertionError("没有这件物品：" + id)));
                } else {
                    order(id);
                }
                Files.writeString(FRAMES.resolve(index + ".txt"), take + "\n");
            }
            Files.writeString(Path.of("../wares-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private void buy(Item goods) {
        int waited = 0;
        while (!host.computeOnServer(server -> stocked(server, goods))) {
            if (++waited > MOST_DAYS) {
                throw new AssertionError(MOST_DAYS + " 天都没摆出 " + goods);
            }
            host.runCommand("time add " + TownShops.DAY);
            context.waitTicks(SETTLE);
        }
        meet(PURSE);
        press(ShopCounter.LOOK);
        for (int i = 0; i < LISTED && !host.computeOnServer(server -> shown(server, goods)); i++) {
            press(ShopCounter.NEXT);
        }
        press(ShopCounter.ASK);
        press(ShopCounter.PAY);
        receive(goods);
    }

    private void order(Identifier id) {
        var order = SmithOrders.at(Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, SMITH)).stream()
                .filter(entry -> entry.id().equals(id)).findFirst().orElseThrow(() -> new AssertionError("铁匠不接 " + id));
        meet(WAGES);
        host.runOnServer(server -> order.materials().forEach(material ->
                player(server).getInventory().placeItemBackInInventory(new ItemStack(material.item(), material.count()))));
        press(ShopCounter.ORDER);
        for (int i = 0; i < LISTED && !host.computeOnServer(server -> MerchantsMod.COUNTER.proposed(player(server).getUUID())
                .filter(id::equals).isPresent()); i++) {
            press(ShopCounter.OTHER);
        }
        press(ShopCounter.COMMISSION);
        host.runCommand("time add " + order.days() * TownShops.DAY);
        context.waitTicks(SETTLE);
        host.runOnServer(server -> MerchantsMod.COUNTER.greet(player(server), TownShopsClientTest.keeper(server, post, SMITH)));
        roll(READ);
        press(ShopCounter.COLLECT);
        press(ShopCounter.FETCH);
        receive(order.result().getItem());
    }

    /** 站到柜前搭话，身上只带钱。 */
    private void meet(int purse) {
        context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false /* clearSentMessageHistory */));
        host.runOnServer(server -> {
            var player = player(server);
            var keeper = TownShopsClientTest.keeper(server, post, SMITH);
            player.setGameMode(GameType.SURVIVAL);
            var inventory = player.getInventory();
            inventory.clearContent();
            inventory.setSelectedSlot(0);
            var rest = new ItemStack(BuiltInRegistries.ITEM.getOptional(ShopGoods.COPPER_CASH).orElseThrow(), purse);
            for (int slot = 1; !rest.isEmpty(); slot++) {
                inventory.setItem(slot, rest.split(rest.getMaxStackSize()));
            }
            var at = keeper.position().add(Vec3.directionFromRotation(0, keeper.getYRot()).scale(FRONT));
            var way = keeper.getEyePosition().subtract(at.add(0, player.getEyeHeight(), 0));
            player.teleportTo(player.level(), at.x, at.y, at.z, Set.of(),
                    (float) (Mth.atan2(way.z, way.x) * Mth.RAD_TO_DEG) - 90,
                    (float) -(Mth.atan2(way.y, way.horizontalDistance()) * Mth.RAD_TO_DEG), true /* setCamera */);
            MerchantsMod.COUNTER.greet(player, keeper);
        });
        context.waitTicks(SETTLE);
        roll(READ);
    }

    private void press(int button) {
        host.runOnServer(server -> MerchantsMod.COUNTER.press(player(server), button));
        roll(READ);
    }

    /** 东西到了身上：拿到手里，让画面里看得见。 */
    private void receive(Item goods) {
        boolean got = host.computeOnServer(server -> {
            var inventory = player(server).getInventory();
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                if (inventory.getItem(slot).is(goods)) {
                    var stack = inventory.getItem(slot);
                    inventory.setItem(slot, inventory.getItem(0));
                    inventory.setItem(0, stack);
                    return true;
                }
            }
            return false;
        });
        if (!got) {
            throw new AssertionError("没拿到 " + goods);
        }
        roll(SETTLE);
    }

    private void roll(int ticks) {
        for (int i = 0; i < ticks; i++) {
            var file = folder.resolve("%05d.png".formatted(frame++));
            context.runOnClient(client -> ClientFrames.capture(client, file, WIDTH, HEIGHT));
            context.waitTick();
        }
    }

    private boolean stocked(MinecraftServer server, Item goods) {
        var keeper = TownShopsClientTest.keeper(server, post, SMITH);
        TownShops.get(server.overworld()).open(server.overworld(), keeper, TownShops.kind(keeper).orElseThrow());
        return ShopGoods.listed(keeper, TownShops.kind(keeper).orElseThrow(), TownShops.day(server.overworld())).stream()
                .anyMatch(listed -> listed.left() > 0 && listed.lot().stack().is(goods));
    }

    private boolean shown(MinecraftServer server, Item goods) {
        var keeper = TownShopsClientTest.keeper(server, post, SMITH);
        int lot = MerchantsMod.COUNTER.lot(player(server).getUUID());
        return ShopGoods.listed(keeper, TownShops.kind(keeper).orElseThrow(), TownShops.day(server.overworld())).stream()
                .anyMatch(listed -> listed.lot().index() == lot && listed.lot().stack().is(goods));
    }

    private static ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayers().getFirst();
    }
}
