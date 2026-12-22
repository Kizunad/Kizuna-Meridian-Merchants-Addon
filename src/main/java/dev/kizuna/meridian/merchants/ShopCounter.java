package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.story.fabric.MerchantStandings;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToIntFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;

/**
 * 铺子里的对话：看货、问价、买下、卖东西，全在聊天对话框里，走选项按钮和选项回显（和鬼市同一套范式）。
 *
 * <ol>
 *   <li>走近柜台（或潜行右键掌柜）：掌柜按你的声望招呼一句。不做你生意的，说完就不理你；</li>
 *   <li>「看货」：今天摆的货一件件拿给你看，每件一句旁白；「问价」报价，价钱由声望价码规则定；</li>
 *   <li>「买下」：钱走 Currency 的真实账，不够时掌柜有一句话；成交当面交货；</li>
 *   <li>「卖东西」：掌柜看你包里有什么他收的，挑一件开价；「卖给他」成交。</li>
 * </ol>
 *
 * <p>每人一份对话状态（只在内存里，重启后旧按钮作废）；每组按钮一个序号，新的一组一出，旧按钮就点不动了。
 */
final class ShopCounter {
    static final Identifier ACTION = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "trade");
    static final int LOOK = 1;
    static final int NEXT = 2;
    static final int ASK = 3;
    static final int PAY = 4;
    static final int SELL = 5;
    static final int HAND = 6;
    static final int LEAVE = 7;
    /** 走近到这么近就招呼；走开这么远就算离开柜台。 */
    static final double GREET = 3;
    private static final double WANDER = 8;
    /** 掌柜这么远以内有原版村民，就算在村里，计村子口碑。 */
    static final int VILLAGE = 48;
    private static final int UUID_LENGTH = 36;
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper");
    private static final AtomicLong STEPS = new AtomicLong(1);
    private static final String ECHO = MerchantsMod.KEY + "echo";
    private static final String EXPIRED = MerchantsMod.KEY + "expired";
    private static final Map<Integer, String> LABELS = Map.of(LOOK, "look", NEXT, "next", ASK, "ask", PAY, "pay",
            SELL, "sell", HAND, "hand", LEAVE, "leave");

    /** 读玩家品德的地方：正式运行读剧情的公开入口；GameTest 换成指定的值，不必先走一遍出身和剧情。 */
    static ToIntFunction<ServerPlayer> morality = MerchantStandings::morality;

    /** 一次点选：会话是掌柜的身份，序号是这组按钮的号，选项是动作。 */
    record Selection(String session, long revision, int option) {
        CompoundTag payload() {
            var tag = new CompoundTag();
            tag.putString("session", session);
            tag.putLong("revision", revision);
            tag.putInt("option", option);
            return tag;
        }

        static Optional<Selection> read(Optional<Tag> payload) {
            if (payload.orElse(null) instanceof CompoundTag tag
                    && tag.get("revision") instanceof LongTag revision && tag.get("option") instanceof IntTag option) {
                String session = tag.getStringOr("session", "");
                if (session.length() == UUID_LENGTH) {
                    return Optional.of(new Selection(session, revision.value(), option.value()));
                }
            }
            return Optional.empty();
        }
    }

    private static final class Talk {
        final UUID keeper;
        final MerchantKind kind;
        long step;
        /** 眼下这组按钮里有哪些动作；不在里头的点选不认。 */
        Set<Integer> offered = Set.of();
        int lot = -1;
        long price;
        ShopGoods.Offer offer;
        long bid;

        Talk(UUID keeper, MerchantKind kind) {
            this.keeper = keeper;
            this.kind = kind;
        }
    }

    private final Map<UUID, Talk> talks = new HashMap<>();
    private final Map<UUID, Set<String>> greeted = new HashMap<>();

    // ---------- 声望 ----------

    /** 这位掌柜此刻怎么看这位玩家：品德，加上掌柜附近有村民时的村子口碑。 */
    static Verdict judge(ServerPlayer player, MerchantKind kind, Mob keeper) {
        var gossip = MerchantStandings.gossip(player, keeper.blockPosition(), VILLAGE);
        var reputation = new Reputation(morality.applyAsInt(player), gossip, OptionalInt.empty());
        var verdict = MerchantStanding.judge(kind.leaning(), reputation);
        if (TownShops.get(player.level()).wary(player.level(), keeper, player.getUUID())) {
            // 他杀了同聚落的掌柜，还没过几天：这里的掌柜对他冷淡一档（用户 12-18）。
            return cooled(verdict);
        }
        return verdict;
    }

    /** 冷一档加的价（千分比）：大致是品德表里相邻两档之间的差。 */
    static final int CHILL = 1150;

    /** 话档往疏远挪一档、价码加一成半；本来就最冷的那档（提防）再冷就不做。 */
    static Verdict cooled(Verdict verdict) {
        if (!verdict.serves()) {
            return verdict;
        }
        var tones = MerchantStanding.Tone.values();
        var tone = tones[Math.min(verdict.tone().ordinal() + 1, tones.length - 1)];
        if (tone == MerchantStanding.Tone.REFUSE) {
            return new Verdict(false /* serves */, 0, tone, verdict.band());
        }
        int permille = Math.clamp((long) verdict.permille() * CHILL / MerchantStanding.PAR, MerchantStanding.FLOOR,
                MerchantStanding.CEILING);
        return new Verdict(true /* serves */, permille, tone, verdict.band());
    }

    // ---------- 走近与离开 ----------

    /** 每秒看一眼：走远了就算离开柜台；走近哪位掌柜，今天头一回就招呼。 */
    void tick(ServerPlayer player) {
        var talk = talks.get(player.getUUID());
        if (talk != null) {
            var keeper = keeper(player, talk);
            if (keeper == null) {
                talks.remove(player.getUUID());
            }
        }
        var level = player.level();
        var nearby = level.getEntitiesOfClass(Mob.class, new AABB(player.blockPosition()).inflate(GREET),
                mob -> mob.entityTags().contains(TownShops.KEEPER));
        for (var keeper : nearby) {
            String visit = keeper.getUUID() + "/" + TownShops.day(level);
            if (greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>()).add(visit)) {
                greet(player, keeper);
                return;
            }
        }
    }

    void forget(UUID player) {
        talks.remove(player);
        greeted.remove(player);
    }

    /** 搭话：掌柜按玩家的品德段招呼一句，称呼和语气都在这一句里。不做生意的说完就不再给按钮。 */
    void greet(ServerPlayer player, Mob keeper) {
        var kind = TownShops.kind(keeper);
        if (kind.isEmpty()) {
            return;
        }
        var level = player.level();
        greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>())
                .add(keeper.getUUID() + "/" + TownShops.day(level));
        TownShops.get(level).open(level, keeper, kind.get());
        var verdict = judge(player, kind.get(), keeper);
        say(player, kind.get(), "greet." + verdict.band().key);
        talks.remove(player.getUUID());
        if (!verdict.serves()) {
            return;
        }
        var talk = new Talk(keeper.getUUID(), kind.get());
        talks.put(player.getUUID(), talk);
        if (kind.get().buys().isEmpty()) {
            offer(player, talk, LOOK, LEAVE);
        } else {
            offer(player, talk, LOOK, SELL, LEAVE);
        }
    }

    // ---------- 点选 ----------

    /** 原版自定义点击包：只接本仓的动作，别的交回去。 */
    boolean clicked(ServerPlayer player, ServerboundCustomClickActionPacket packet) {
        if (!ACTION.equals(packet.id())) {
            return false;
        }
        var reply = Selection.read(packet.payload()).map(selection -> choose(player, selection))
                .orElseGet(() -> Optional.of(Component.translatable(EXPIRED)));
        reply.ifPresent(line -> player.sendSystemMessage(line.copy().withStyle(ChatFormatting.GRAY)));
        return true;
    }

    /** 一次点选：返回空表示这一步已经办了、话也说了；返回一句话表示这一步不成。 */
    Optional<Component> choose(ServerPlayer player, Selection choice) {
        var talk = talks.get(player.getUUID());
        if (talk == null || talk.step != choice.revision() || !talk.keeper.toString().equals(choice.session())
                || !talk.offered.contains(choice.option())) {
            return Optional.of(Component.translatable(EXPIRED));
        }
        var keeper = keeper(player, talk);
        if (keeper == null) {
            talks.remove(player.getUUID());
            return Optional.of(Component.translatable(EXPIRED));
        }
        // 两次点选之间品德可能变了（刚做了一件事），每一步都重新看一眼。
        var verdict = judge(player, talk.kind, keeper);
        if (!verdict.serves()) {
            talks.remove(player.getUUID());
            say(player, talk.kind, "greet." + verdict.band().key);
            return Optional.empty();
        }
        player.sendSystemMessage(Component.translatable(ECHO, label(choice.option())).withStyle(ChatFormatting.GOLD));
        switch (choice.option()) {
            case LOOK, NEXT -> browse(player, talk, keeper);
            case ASK -> ask(player, talk, keeper, verdict);
            case PAY -> pay(player, talk, keeper);
            case SELL -> appraise(player, talk, keeper, verdict);
            case HAND -> hand(player, talk, keeper);
            case LEAVE -> {
                talks.remove(player.getUUID());
                say(player, talk.kind, "leave");
            }
            default -> {
                return Optional.of(Component.translatable(MerchantsMod.KEY + "unavailable"));
            }
        }
        return Optional.empty();
    }

    // ---------- 买 ----------

    private void browse(ServerPlayer player, Talk talk, Mob keeper) {
        var level = player.level();
        var wares = ShopGoods.listed(keeper, talk.kind, TownShops.day(level)).stream()
                .filter(listed -> listed.left() > 0).toList();
        if (wares.isEmpty()) {
            talk.lot = -1;
            say(player, talk.kind, "empty");
            offerSellOrLeave(player, talk);
            return;
        }
        var shown = wares.stream().filter(listed -> listed.lot().index() > talk.lot).findFirst()
                .orElse(wares.getFirst());
        talk.lot = shown.lot().index();
        talk.price = 0;
        say(player, talk.kind, "show", shown.lot().stack().getHoverName(), shown.left());
        offer(player, talk, ASK, NEXT, LEAVE);
    }

    private Optional<ShopGoods.Listed> current(ServerPlayer player, Talk talk, Mob keeper) {
        return ShopGoods.listed(keeper, talk.kind, TownShops.day(player.level())).stream()
                .filter(listed -> listed.lot().index() == talk.lot && listed.left() > 0).findFirst();
    }

    private void ask(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        var ware = current(player, talk, keeper);
        if (ware.isEmpty()) {
            say(player, talk.kind, "gone");
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        talk.price = verdict.ask(ware.get().lot().price());
        say(player, talk.kind, "quote." + verdict.tone().key, ware.get().lot().stack().getHoverName());
        cost(player, talk.price);
        offer(player, talk, PAY, NEXT, LEAVE);
    }

    private void pay(ServerPlayer player, Talk talk, Mob keeper) {
        var ware = current(player, talk, keeper);
        if (ware.isEmpty() || talk.price <= 0) {
            say(player, talk.kind, "gone");
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        var money = CurrencyService.get(player.level().getServer());
        var goods = ware.get().lot().stack().copyWithCount(1);
        var branch = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID,
                "buy/" + TownShops.day(player.level()) + "/" + talk.lot);
        var operation = CurrencyService.operationId(player.getUUID(), keeper.getUUID(), branch, (int) talk.step);
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(talk.price), goods);
            money.settle(operation, quote);
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        // 成交以后从头翻：「看下一件」先拿出还剩的第一样。
        talk.price = 0;
        talk.lot = -1;
        say(player, talk.kind, "sold", goods.getHoverName());
        offer(player, talk, NEXT, LEAVE);
    }

    /** 钱不够说 {@code funds}；收不下时，满的是掌柜（这笔里的 {@code keeper} 一方）说 full，是客人说 cannot。 */
    private static String refusal(TradeRejected rejected, String funds, TradeRejected.Full keeper) {
        if (rejected.reason() == TradeRejected.Reason.FUNDS) {
            return funds;
        }
        return rejected.full() == keeper ? "full" : "cannot";
    }

    // ---------- 卖 ----------

    private void appraise(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        talk.offer = null;
        var offer = ShopGoods.offer(player, talk.kind);
        if (offer.isEmpty()) {
            say(player, talk.kind, "nothing");
            offer(player, talk, LOOK, LEAVE);
            return;
        }
        long bid = verdict.bid(offer.get().want().price());
        if (ShopGoods.cash(keeper) < bid) {
            say(player, talk.kind, "poor");
            offer(player, talk, LOOK, LEAVE);
            return;
        }
        talk.offer = offer.get();
        talk.bid = bid;
        say(player, talk.kind, "want." + verdict.tone().key, offer.get().goods().getHoverName());
        cost(player, bid);
        offer(player, talk, HAND, LOOK, LEAVE);
    }

    private void hand(ServerPlayer player, Talk talk, Mob keeper) {
        if (talk.offer == null) {
            say(player, talk.kind, "nothing");
            offer(player, talk, LOOK, LEAVE);
            return;
        }
        var money = CurrencyService.get(player.level().getServer());
        var branch = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "sell/" + TownShops.day(player.level()));
        var operation = CurrencyService.operationId(player.getUUID(), keeper.getUUID(), branch, (int) talk.step);
        var goods = talk.offer.goods();
        talk.offer = null;
        try {
            var quote = money.quote(money.merchant(keeper), money.player(player), copper(talk.bid), goods);
            money.settle(operation, quote);
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "poor", TradeRejected.Full.PAYER));
            offer(player, talk, LOOK, LEAVE);
            return;
        }
        say(player, talk.kind, "bought", goods.getHoverName());
        offer(player, talk, SELL, LOOK, LEAVE);
    }

    private void offerSellOrLeave(ServerPlayer player, Talk talk) {
        if (talk.kind.buys().isEmpty()) {
            offer(player, talk, LEAVE);
        } else {
            offer(player, talk, SELL, LEAVE);
        }
    }

    // ---------- 文字与按钮 ----------

    private static Mob keeper(ServerPlayer player, Talk talk) {
        if (player.level().getEntity(talk.keeper) instanceof Mob mob && mob.isAlive()
                && mob.position().closerThan(player.position(), WANDER)) {
            return mob;
        }
        return null;
    }

    static Price copper(long units) {
        return new Price(COPPER, units);
    }

    static Component label(int action) {
        return Component.translatable(MerchantsMod.KEY + "act." + LABELS.getOrDefault(action, "leave"));
    }

    /** 掌柜的话、旁白：键在这类商人自己名下（{@code merchant.<命名空间>.<名>.<后缀>}）。 */
    private static void say(ServerPlayer player, MerchantKind kind, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(kind.key() + suffix, args)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    private static void cost(ServerPlayer player, long copper) {
        player.sendSystemMessage(Component.translatable(MerchantsMod.KEY + "cost",
                CurrencyMod.catalog().format(copper(copper))).withStyle(ChatFormatting.DARK_GRAY));
    }

    /** 新一组按钮：旧按钮随之作废。 */
    private void offer(ServerPlayer player, Talk talk, int... actions) {
        talk.step = STEPS.incrementAndGet();
        talk.offered = java.util.Arrays.stream(actions).boxed().collect(java.util.stream.Collectors.toUnmodifiableSet());
        MutableComponent line = Component.empty();
        for (int index = 0; index < actions.length; index++) {
            var selection = new Selection(talk.keeper.toString(), talk.step, actions[index]);
            var hint = Component.translatable(MerchantsMod.KEY + "act." + LABELS.get(actions[index]) + ".hint");
            if (index > 0) {
                line.append(" ");
            }
            line.append(Component.literal("[").append(label(actions[index])).append("]").withStyle(style -> style
                    .withColor(ChatFormatting.GOLD)
                    .withClickEvent(new ClickEvent.Custom(ACTION, Optional.of(selection.payload())))
                    .withHoverEvent(new HoverEvent.ShowText(hint))));
        }
        player.sendSystemMessage(line);
    }

    // ---------- 测试读数 ----------

    /** 这位客人眼下这组按钮的序号；没在柜台前说话时为 -1。 */
    long step(UUID player) {
        var talk = talks.get(player);
        return talk == null ? -1 : talk.step;
    }

    /** 这位客人眼下问到的价（文）；没问价时为 0。 */
    long price(UUID player) {
        var talk = talks.get(player);
        return talk == null ? 0 : talk.price;
    }

    long bid(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.offer == null ? 0 : talk.bid;
    }

    int lot(UUID player) {
        var talk = talks.get(player);
        return talk == null ? -1 : talk.lot;
    }

    /** 测试用：替这位客人点下当前这组按钮里的某个动作。 */
    Optional<Component> press(ServerPlayer player, int action) {
        var talk = talks.get(player.getUUID());
        String session = talk == null ? new UUID(0, 0).toString() : talk.keeper.toString();
        return choose(player, new Selection(session, step(player.getUUID()), action));
    }
}
