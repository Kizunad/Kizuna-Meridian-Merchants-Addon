package dev.kizuna.meridian.merchants;

import com.mojang.authlib.GameProfile;
import dev.kizuna.meridian.technique.fabric.testing.RecordingConnection;
import dev.kizuna.meridian.technique.fabric.testing.TestPlayers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * 一位客人站在一位掌柜面前：掌柜坐在测试场地里的一格柜台后头，客人是登录进服的假玩家。
 * 客人的品德经 {@link ShopCounter#morality} 指定，不必先走出身和剧情（剧情那边的 GameTest 核真实读法）。
 */
final class ShopFixture implements AutoCloseable {
    static final Identifier UPRIGHT = Identifier.parse("meridian_merchants_gametest:upright");
    static final Identifier NEUTRAL = Identifier.parse("meridian_merchants_gametest:neutral");
    static final Identifier CROOKED = Identifier.parse("meridian_merchants_gametest:crooked");
    static final int BREAD = 100;
    static final int BREAD_STOCK = 3;
    static final int TILL = 64;
    static final int WOOL = 10;
    private static final Map<UUID, Integer> MORALITY = new ConcurrentHashMap<>();
    private static final int NAME = 8;

    static {
        ShopCounter.morality = player -> MORALITY.getOrDefault(player.getUUID(), 0);
    }

    final GameTestHelper test;
    final ServerLevel level;
    final ServerPlayer player;
    final RecordingConnection connection;
    final MerchantKind kind;
    final Mob keeper;
    final String settlement;

    ShopFixture(GameTestHelper test, Identifier kindId, int morality) {
        this(test, kindId, morality, test.absolutePos(new BlockPos(1, 1, 1)));
    }

    /** 柜台另放一处；那一处的区块要先载好。 */
    ShopFixture(GameTestHelper test, Identifier kindId, int morality, BlockPos post) {
        this.test = test;
        level = test.getLevel();
        kind = MerchantKinds.get(kindId).orElseThrow(() -> new IllegalStateException("测试商人没登记 " + kindId));
        level.setBlockAndUpdate(post.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(post, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(post.above(), Blocks.AIR.defaultBlockState());
        settlement = "gametest@" + UUID.randomUUID();
        keeper = TownShops.get(level).seat(level, settlement, post, 0, kind)
                .orElseThrow(() -> new IllegalStateException("掌柜没坐下"));
        var id = UUID.randomUUID();
        MORALITY.put(id, morality);
        var profile = new GameProfile(id, "shop_" + id.toString().substring(0, NAME));
        player = new ServerPlayer(level.getServer(), level, profile, ClientInformation.createDefault());
        // 带上动画的 play / stop 通道：不带的话握手期（600 刻）一过就被 Players-Animation 踢下线，长测试后半段等于没人看着。
        connection = new RecordingConnection(List.of(
                Identifier.parse("kizuna_players_animation:play"),
                Identifier.parse("kizuna_players_animation:stop")));
        TestPlayers.logIn(player, connection);
        player.getInventory().clearContent();
        var spot = post.east();
        level.setBlockAndUpdate(spot.below(), Blocks.STONE.defaultBlockState());
        player.setPos(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
    }

    void morality(int value) {
        MORALITY.put(player.getUUID(), value);
    }

    static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).orElseThrow();
    }

    /** 清空背包再放进这些东西；超过一组上限的拆成几组放（一格放不下 150 文，存档也认不得）。 */
    void carry(ItemStack... stacks) {
        var inventory = player.getInventory();
        inventory.clearContent();
        int slot = 0;
        for (var stack : stacks) {
            var rest = stack.copy();
            while (!rest.isEmpty()) {
                inventory.setItem(slot++, rest.split(rest.getMaxStackSize()));
            }
        }
    }

    static ItemStack copper(int count) {
        return new ItemStack(item("meridian_currency:copper_cash"), count);
    }

    int carried(Item item) {
        int total = 0;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (inventory.getItem(slot).is(item)) {
                total += inventory.getItem(slot).getCount();
            }
        }
        return total;
    }

    int stocked(Item item) {
        return dev.kizuna.meridian.inventory.MobInventories.open(keeper).snapshot().stream()
                .filter(stack -> stack.is(item)).mapToInt(ItemStack::getCount).sum();
    }

    ShopCounter counter() {
        return MerchantsMod.COUNTER;
    }

    void greet() {
        counter().greet(player, keeper);
    }

    /** 点当前这组按钮里的一个动作；这一步不成时断言失败并带上原因。 */
    void press(int action) {
        var reply = counter().press(player, action);
        test.assertTrue(reply.isEmpty(), "点选没办成：" + reply.map(c -> c.getString()).orElse(""));
    }

    long step() {
        return counter().step(player.getUUID());
    }

    /** 客人收到过的聊天行里的翻译键，按先后排（服务端不带模组语言文件，核键名不核原文）。 */
    List<String> keys() {
        return connection.packets().stream()
                .filter(ClientboundSystemChatPacket.class::isInstance)
                .map(packet -> ((ClientboundSystemChatPacket) packet).content().getContents())
                .filter(TranslatableContents.class::isInstance)
                .map(contents -> ((TranslatableContents) contents).getKey())
                .toList();
    }

    @Override
    public void close() {
        counter().forget(player.getUUID());
        MORALITY.remove(player.getUUID());
        connection.disconnectFromClient();
        keeper.discard();
    }
}
