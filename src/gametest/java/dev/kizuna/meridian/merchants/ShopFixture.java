package dev.kizuna.meridian.merchants;

import com.mojang.authlib.GameProfile;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.MerchantOffers;
import dev.kizuna.meridian.currency.MerchantService;
import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.currency.TradeWire;
import dev.kizuna.meridian.technique.fabric.testing.RecordingConnection;
import dev.kizuna.meridian.technique.fabric.testing.TestPlayers;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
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
                Identifier.parse("kizuna_players_animation:stop"),
                // 生人每刻查这几条必装的界面通道，缺了身体就停着，开不了脉、读不了卷。
                Identifier.parse("meridian:body_view"), Identifier.parse("meridian:gathering_response"),
                Identifier.parse("meridian:opening_response"), Identifier.parse("meridian_progression:event"),
                // 客户端认得交易窗的几种包，开窗、回话、收窗才发得过来。
                TradeWire.Open.TYPE.id(), TradeWire.Reply.TYPE.id(), TradeWire.Close.TYPE.id()));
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

    /** 眼前是哪位掌柜；没另说就是柜台后这位。 */
    private Mob facing;

    private Mob facing() {
        return facing == null ? keeper : facing;
    }

    void greet() {
        counter().greet(player, facing());
    }

    /** 走到另一位掌柜面前。 */
    void face(Mob other) {
        facing = other;
        greet();
    }

    /** 界面已经由别处开在这个人面前。 */
    void at(Mob other) {
        facing = other;
    }

    /** 右键掌柜；开了交易界面就返回那一包，没开为空。 */
    Optional<TradeWire.Open> visit() {
        return visit(counter());
    }

    private Optional<TradeWire.Open> visit(ShopCounter desk) {
        return opens(() -> desk.visit(player, facing()));
    }

    /** 走右键人物的事件，不直接叫柜台：整合包里谁挂在这个事件上、排在谁前头，都算在内。 */
    Optional<TradeWire.Open> rightClick() {
        return opens(() -> UseEntityCallback.EVENT.invoker()
                .interact(player, player.level(), InteractionHand.MAIN_HAND, facing(), null));
    }

    private Optional<TradeWire.Open> opens(Runnable act) {
        int before = opened().size();
        act.run();
        var now = opened();
        return now.size() > before ? Optional.of(now.getLast()) : Optional.empty();
    }

    private List<TradeWire.Open> opened() {
        return connection.packets().stream().filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(packet -> ((ClientboundCustomPayloadPacket) packet).payload())
                .filter(TradeWire.Open.class::isInstance).map(TradeWire.Open.class::cast).toList();
    }

    boolean trading() {
        return TradeCounter.trading(player, facing());
    }

    /** 重新走上前，能不能办这件事：对话框里有这个按钮，或者界面上方有。 */
    boolean can(int action) {
        var window = visit();
        return counter().offers(player.getUUID(), action) || window.filter(open -> button(open, action)).isPresent();
    }

    private static boolean button(TradeWire.Open open, int action) {
        return open.buttons().stream().anyMatch(button -> button.id().equals(ShopCounter.service(action)));
    }

    /** 做一个动作：对话框里眼下有这个按钮就点它，没有就右键掌柜、点界面上方的按钮（走真实的包）。 */
    void press(int action) {
        press(counter(), action);
    }

    void press(ShopCounter desk, int action) {
        if (!desk.offers(player.getUUID(), action)) {
            var window = visit(desk);
            if (window.isPresent()) {
                test.assertTrue(button(window.get(), action), "界面上没有这个按钮：" + ShopCounter.service(action));
                new ServerboundCustomPayloadPacket(new TradeWire.Serve(window.get().session(), ShopCounter.service(action)))
                        .handle(player.connection);
                test.assertFalse(trading(), "点了按钮界面没关：" + ShopCounter.service(action));
                return;
            }
        }
        var reply = desk.press(player, action);
        test.assertTrue(reply.isEmpty(), "点选没办成：" + reply.map(c -> c.getString()).orElse(""));
    }

    // ---------- 交易界面 ----------

    private MerchantService merchants() {
        return CurrencyService.get(level.getServer()).merchants();
    }

    private int sequence;

    /** 界面里此刻的两页货；没开着就先右键。 */
    MerchantService.View view() {
        if (!trading()) {
            test.assertTrue(visit().isPresent(), "交易界面没打开 " + keys());
        }
        return merchants().view(player, opened().getLast().session());
    }

    Optional<MerchantOffers.Row> row(MerchantOffers.Page page, Item goods) {
        var stock = view().stock();
        return (page == MerchantOffers.Page.BUY ? stock.buy() : stock.sell()).stream()
                .filter(row -> row.goods().is(goods)).findFirst();
    }

    long price(MerchantOffers.Page page, Item goods) {
        return row(page, goods).orElseThrow(() -> new IllegalStateException("界面里没有 " + goods)).price().units();
    }

    MerchantService.Quoted quote(MerchantOffers.Page page, Item goods, int lots) {
        var view = view();
        var rows = page == MerchantOffers.Page.BUY ? view.stock().buy() : view.stock().sell();
        int index = 0;
        while (index < rows.size() && !rows.get(index).goods().is(goods)) {
            index++;
        }
        test.assertTrue(index < rows.size(), "界面里没有 " + goods);
        return merchants().select(player, view.session(),
                new MerchantService.Selection(view.version(), page, index, lots, ++sequence));
    }

    void confirm(MerchantService.Quoted quote) {
        merchants().confirm(player, quote.ticket());
    }

    /** 在界面里买一份、卖一件。 */
    void buy(Item goods) {
        confirm(quote(MerchantOffers.Page.BUY, goods, 1));
    }

    void sell(Item goods) {
        confirm(quote(MerchantOffers.Page.SELL, goods, 1));
    }

    /** 走真实的包在卖货那页点一件，取窗里右栏写的那句话；没写就是空的。 */
    Component told(Item goods) {
        var view = view();
        var rows = view.stock().sell();
        int index = 0;
        while (index < rows.size() && !rows.get(index).goods().is(goods)) {
            index++;
        }
        test.assertTrue(index < rows.size(), "界面里没有 " + goods);
        new ServerboundCustomPayloadPacket(new TradeWire.Pick(view.session(),
                new MerchantService.Selection(view.version(), MerchantOffers.Page.SELL, index, 1, ++sequence)))
                .handle(player.connection);
        return connection.packets().stream().filter(ClientboundCustomPayloadPacket.class::isInstance)
                .map(packet -> ((ClientboundCustomPayloadPacket) packet).payload())
                .filter(TradeWire.Reply.class::isInstance).map(TradeWire.Reply.class::cast)
                .filter(reply -> reply.sequence() == sequence).findFirst().orElseThrow().notice();
    }

    /** 这一笔该做不成，返回缘由。 */
    TradeRejected refused(MerchantOffers.Page page, Item goods) {
        try {
            quote(page, goods, 1);
        } catch (TradeRejected rejected) {
            return rejected;
        }
        throw new IllegalStateException("该做不成的买卖报出了价：" + goods);
    }

    long step() {
        return counter().step(player.getUUID());
    }

    /** 掌柜在聊天框里说过的话（别的模组和原版的行不算）。 */
    List<String> said() {
        return keys().stream().filter(key -> key.startsWith(kind.key())).toList();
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
