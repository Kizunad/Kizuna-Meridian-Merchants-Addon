package dev.kizuna.meridian.merchants;

import dev.kizuna.backpack3d.api.WornAccessories;
import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.currency.Stall;
import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.merchants.api.SmithOrder;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.story.api.StoryEncounters;
import dev.kizuna.meridian.story.fabric.MerchantStandings;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.timeline.fabric.Timeline;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

/**
 * 掌柜怎么接待客人。买卖在交易界面里（{@link ShopDesk}）；当东西、赎当、磨刀、定打、取货在聊天对话框里，
 * 走选项按钮和选项回显（和鬼市同一套范式）。
 *
 * <ol>
 *   <li>走近柜台：掌柜按你的声望招呼一句，不用回话；</li>
 *   <li>右键掌柜：开交易界面，买卖都在里头。不做你生意的不开，只说那一句；</li>
 *   <li>界面上方的按钮（定打、当东西这些）：点了关界面，接着在对话框里谈；</li>
 *   <li>不做你生意，或者手上正忙：当在这儿的、定在这儿的照样认，给对话框按钮。</li>
 * </ol>
 *
 * <p>每人一份对话状态（只在内存里，重启后旧按钮作废）；每组按钮一个序号，新的一组一出，旧按钮就点不动了。
 */
final class ShopCounter {
    static final Identifier ACTION = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "trade");
    /** 谈完别的，回头看货：开交易界面。 */
    static final int TRADE = 1;
    static final int LEAVE = 7;
    static final int PAWN = 8;
    static final int PLEDGE = 9;
    static final int REDEEM = 10;
    static final int RECLAIM = 11;
    static final int WHET = 12;
    static final int ENTRUST = 13;
    static final int ORDER = 14;
    static final int OTHER = 15;
    static final int COMMISSION = 16;
    static final int COLLECT = 17;
    static final int FETCH = 18;
    /** 不做你生意的铺子也认账：只剩赎当、取定货这几样能点。 */
    private static final Set<Integer> HONOURED = Set.of(REDEEM, RECLAIM, COLLECT, FETCH, LEAVE);
    private static final String PAWNING = MerchantsMod.KEY + "pawn.";
    /** 走近到这么近就招呼；走开这么远就算离开柜台。 */
    static final double GREET = 3;
    static final double WANDER = 8;
    /** 掌柜这么远以内有原版村民，就算在村里，计村子口碑。 */
    static final int VILLAGE = 48;
    private static final int UUID_LENGTH = 36;
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper");
    /** 剧情记的杀掌柜那一笔，在事迹账里的种类。 */
    static final String KEEPER_KILLED = "meridian_story:" + MerchantsMod.SLAIN_KEEPER;
    private static final String ECHO = MerchantsMod.KEY + "echo";
    /** 招呼记录的后缀：来时他手上有活，只说过一声。 */
    private static final String BUSY = "/busy";
    private static final String EXPIRED = MerchantsMod.KEY + "expired";
    private static final Map<Integer, String> LABELS = Map.ofEntries(Map.entry(TRADE, "trade"),
            Map.entry(LEAVE, "leave"), Map.entry(PAWN, "pawn"), Map.entry(PLEDGE, "pledge"),
            Map.entry(REDEEM, "redeem"), Map.entry(RECLAIM, "reclaim"), Map.entry(WHET, "whet"),
            Map.entry(ENTRUST, "entrust"), Map.entry(ORDER, "order"), Map.entry(OTHER, "other"),
            Map.entry(COMMISSION, "commission"), Map.entry(COLLECT, "collect"), Map.entry(FETCH, "fetch"));

    /** 读玩家品德的地方：正式运行读剧情的公开入口；GameTest 换成指定的值，不必先走一遍出身和剧情。 */
    static ToIntFunction<ServerPlayer> morality = MerchantStandings::morality;
    /** 玩家是不是遮着脸认不出来：正式运行问剧情，GameTest 换成指定的值。 */
    static Predicate<ServerPlayer> stranger = StoryEncounters::stranger;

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
        final Component name;
        final MerchantKind kind;
        /** 走开过：不算正谈着，掌柜该干什么干什么；报过的价和按钮留着，走回来点了接着谈。 */
        boolean wandered;
        /** 掌柜没了或先走了。 */
        boolean gone;
        long step;
        /** 这组按钮要成的那笔交易的号。流水账跨重启留着，号里不能有重启就归零的数；世界时间也会随回档倒回去。 */
        UUID deal;
        /** 眼下这组按钮里有哪些动作；不在里头的点选不认。 */
        Set<Integer> offered = Set.of();
        /** 正谈着当的那一件和当价。 */
        ItemStack pledge = ItemStack.EMPTY;
        long loan;
        Claim claim;
        /** 正谈着磨的那一件（交出去以前的样子）和工钱。 */
        ItemStack blade = ItemStack.EMPTY;
        long fee;
        /** 正谈着定打的那一样和工钱；{@code collecting} 是正要取的那一单。 */
        SmithOrder order;
        long wage;
        SmithOrders.Placed collecting;

        Talk(Mob keeper, MerchantKind kind) {
            this.keeper = keeper.getUUID();
            this.name = keeper.getDisplayName();
            this.kind = kind;
        }
    }

    /** 正要赎的那一笔；ticketed 是凭票，不凭票的是掌柜认得这张脸。 */
    private record Claim(PawnLedger.Pledge pledge, boolean ticketed, long cost) { }

    /** 每位客人和每位掌柜各谈各的，互不顶掉；最近谈的排在最后。 */
    private final Map<UUID, LinkedHashMap<UUID, Talk>> talks = new HashMap<>();
    private long steps = 1;
    private final Map<UUID, Set<String>> greeted = new HashMap<>();

    // ---------- 声望 ----------

    /** 这位掌柜此刻怎么看这位玩家：品德，加上掌柜附近有村民时的村子口碑。 */
    static Verdict judge(ServerPlayer player, MerchantKind kind, Mob keeper) {
        var gossip = MerchantStandings.gossip(player, keeper.blockPosition(), VILLAGE);
        var reputation = new Reputation(morality.applyAsInt(player), gossip, OptionalInt.empty());
        var verdict = MerchantStanding.judge(kind.leaning(), reputation);
        if (covered(player, kind)) {
            return new Verdict(false /* serves */, 0, MerchantStanding.Tone.REFUSE, verdict.band());
        }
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

    private Talk with(UUID player, UUID keeper) {
        return talks.getOrDefault(player, new LinkedHashMap<>()).get(keeper);
    }

    private Talk latest(UUID player) {
        var last = talks.getOrDefault(player, new LinkedHashMap<>()).lastEntry();
        return last == null ? null : last.getValue();
    }

    private void keep(ServerPlayer player, Talk talk) {
        talks.computeIfAbsent(player.getUUID(), ignored -> new LinkedHashMap<>()).putLast(talk.keeper, talk);
    }

    private void drop(ServerPlayer player, UUID keeper) {
        var own = talks.get(player.getUUID());
        if (own != null) {
            own.remove(keeper);
        }
    }

    /** 掌柜死了或被清走：谈着的都说清他不在了。 */
    void gone(UUID keeper) {
        for (var own : talks.values()) {
            var talk = own.get(keeper);
            if (talk != null) {
                talk.gone = true;
            }
        }
    }

    /** 每秒看一眼：走远了就算离开柜台；走近哪位掌柜，今天头一回就招呼。 */
    void tick(ServerPlayer player) {
        for (var talk : talks.getOrDefault(player.getUUID(), new LinkedHashMap<>()).values()) {
            talk.wandered |= keeper(player, talk) == null;
        }
        var level = player.level();
        var nearby = level.getEntitiesOfClass(Mob.class, new AABB(player.blockPosition()).inflate(GREET),
                mob -> mob.entityTags().contains(TownShops.KEEPER));
        for (var keeper : nearby) {
            var seen = greeted.getOrDefault(player.getUUID(), Set.of());
            String visit = visit(keeper);
            // 手上有活时只说一声，不算今天招呼过；正和他谈着的不打断。
            if (!seen.contains(visit) && !talking(player, keeper)
                    && !(MerchantsMod.BENCH.busy(keeper) && seen.contains(visit + BUSY))) {
                greet(player, keeper);
                return;
            }
        }
    }

    private static String visit(Mob keeper) {
        return keeper.getUUID() + "/" + TownShops.day((ServerLevel) keeper.level());
    }

    void forget(UUID player) {
        talks.remove(player);
        greeted.remove(player);
    }

    /** 走近：掌柜按玩家的品德段招呼一句，称呼和语气都在这一句里，不用回话。 */
    void greet(ServerPlayer player, Mob keeper) {
        receive(player, keeper, false /* trade */);
    }

    /** 右键掌柜：开交易界面，那句招呼写在界面上方。不做生意的只说那一句。 */
    void visit(ServerPlayer player, Mob keeper) {
        receive(player, keeper, true /* trade */);
    }

    private void receive(ServerPlayer player, Mob keeper, boolean trade) {
        var kind = TownShops.kind(keeper);
        if (kind.isEmpty()) {
            return;
        }
        var level = player.level();
        boolean busy = MerchantsMod.BENCH.busy(keeper);
        greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>())
                .add(busy ? visit(keeper) + BUSY : visit(keeper));
        TownShops.get(level).open(level, keeper, kind.get());
        var shop = TownShops.get(level).shop(keeper.getUUID());
        if (busy) {
            defer(player, kind.get(), keeper);
            return;
        }
        // 磨好没拿走的先还，不论眼下做不做他的生意。
        shop.ifPresent(home -> MerchantsMod.BENCH.collect(player, keeper,
                PawnLedger.shop(home.settlement(), home.kind())));
        var verdict = judge(player, kind.get(), keeper);
        String greeting = "greet." + verdict.band().key;
        // 界面里另有一处写招呼；不开界面的在聊天框里说。
        if (!trade || !verdict.serves()) {
            welcome(player, kind.get(), verdict);
        }
        // 遮着脸认不出是谁，这一句留到他露脸再说。
        if (!stranger.test(player) && remembersPredecessor(player, keeper)) {
            say(player, kind.get(), "successor.predecessor");
        }
        if (trade || !verdict.serves()) {
            // 只是走近招呼一声的，不动谈到一半的那桩。
            drop(player, keeper.getUUID());
        }
        var talk = new Talk(keeper, kind.get());
        boolean owed = claim(player, talk, keeper, verdict).isPresent();
        boolean ordered = !placed(player, keeper).isEmpty();
        if (!verdict.serves()) {
            if (owed || ordered) {
                keep(player, talk);
                if (owed) {
                    pawnSay(player, "honour");
                } else {
                    SmithBench.say(player, "honour");
                }
                offer(player, talk, owed ? REDEEM : COLLECT, LEAVE);
            }
            return;
        }
        if (!trade) {
            // 只在走近时说：开着交易界面，聊天框里的闲话看不清。
            if (player.getRandom().nextInt(TALK_ONE_IN) == 0) {
                remark(player);
            }
            return;
        }
        var actions = new ArrayList<Integer>();
        if (pawnshop(level, talk, keeper).isPresent()) {
            actions.add(PAWN);
        }
        if (kind.get().smith().isPresent() && shop.isPresent()) {
            actions.add(WHET);
        }
        if (shop.isPresent() && !SmithOrders.at(kind.get().id()).isEmpty()) {
            actions.add(ORDER);
        }
        if (ordered) {
            actions.add(COLLECT);
        }
        // 手里有这家的票（哪怕过了期）就能拿出来问。
        if (owed || ticket(player, talk, keeper) != null) {
            actions.add(REDEEM);
        }
        var services = actions.stream().map(action -> new Stall.Service(service(action), label(action),
                customer -> begin(customer, keeper, action))).toList();
        ShopDesk.open(player, keeper, kind.get(), Component.translatable(kind.get().key() + greeting), services);
    }

    /** 界面上方按钮的号。 */
    static Identifier service(int action) {
        return Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, LABELS.get(action));
    }

    /** 客人在界面上点了定打、当东西这类按钮：界面已经关了，从这一步起在对话框里谈。 */
    private void begin(ServerPlayer player, Mob keeper, int action) {
        TownShops.kind(keeper).ifPresent(kind -> {
            var talk = new Talk(keeper, kind);
            talk.step = ++steps;
            talk.deal = UUID.randomUUID();
            talk.offered = Set.of(action);
            keep(player, talk);
            choose(player, new Selection(keeper.getUUID().toString(), talk.step, action))
                    .ifPresent(line -> player.sendSystemMessage(line.copy().withStyle(ChatFormatting.GRAY)));
        });
    }

    /** 手上有别人的活：买卖等他回了柜台再谈，赎当、取定货照办。 */
    private void defer(ServerPlayer player, MerchantKind kind, Mob keeper) {
        SmithBench.say(player, "busy");
        drop(player, keeper.getUUID());
        var talk = new Talk(keeper, kind);
        var actions = new ArrayList<Integer>();
        if (claim(player, talk, keeper, judge(player, kind, keeper)).isPresent()) {
            actions.add(REDEEM);
        }
        if (!placed(player, keeper).isEmpty()) {
            actions.add(COLLECT);
        }
        if (actions.isEmpty()) {
            return;
        }
        actions.add(LEAVE);
        keep(player, talk);
        offer(player, talk, actions.stream().mapToInt(Integer::intValue).toArray());
    }

    /** 眼下能不能谈新买卖：肯做他生意，手上又没活。 */
    private static boolean open(Verdict verdict, Mob keeper) {
        return verdict.serves() && !MerchantsMod.BENCH.busy(keeper);
    }

    /** 这名玩家是不是正和他谈着，或者开着他的交易界面。 */
    boolean talking(ServerPlayer player, Mob keeper) {
        if (TradeCounter.trading(player, keeper)) {
            return true;
        }
        var talk = with(player.getUUID(), keeper.getUUID());
        return talk != null && !talk.wandered && !talk.gone && keeper(player, talk) != null;
    }

    /** 掌柜先走了：旧按钮作废，界面收起。 */
    void leave(ServerPlayer player, Mob keeper) {
        TradeCounter.dismiss(player, keeper);
        var talk = with(player.getUUID(), keeper.getUUID());
        if (talk != null) {
            talk.gone = true;
        }
    }

    /** 接手的掌柜头一回见到杀了前任的人：招呼完提一句，只提这一回。 */
    private static boolean remembersPredecessor(ServerPlayer player, Mob keeper) {
        var server = player.level().getServer();
        return TownShops.get(player.level()).predecessor(keeper.getUUID()).map(UUID::toString)
                .filter(dead -> Timeline.deedsOf(server, player.getUUID()).stream().anyMatch(deed -> deed.getKnown()
                        && deed.getType().equals(KEEPER_KILLED) && deed.getTarget().equals(dead)))
                .filter(dead -> Timeline.once(server, "merchants/" + dead + "/mentioned/" + player.getUUID())).isPresent();
    }

    /** 走近招呼时，几回里有一回顺口提起玩家做过的一件事。同一位掌柜一天只招呼一回，所以不必太稀。 */
    private static final int TALK_ONE_IN = 2;

    /** 说一句他听来的事：做过什么、传没传开都问剧情；没有可说的就不开口。 */
    static void remark(ServerPlayer player) {
        // 遮着脸做的事也传到了店里，掌柜当新闻说给他听，不知道就是他。
        StoryEncounters.talkedOf(player).or(() -> StoryEncounters.maskedTale(player).flatMap(ShopCounter::maskedLine))
                .ifPresent(line -> murmur(player, line));
    }

    /** 「有个蒙面人」做的那件事该说哪一句：抢书卷、杀人各一句；别的缘由没有对得上的话，不开口。 */
    static Optional<String> maskedLine(String reason) {
        if (reason.equals("fallen.wrested")) {
            return Optional.of("masked_robber");
        }
        // 剧情记杀人的缘由，末一段都是 killed 或 slain 打头（slain_keeper、slain_disciple）。
        var act = reason.substring(reason.lastIndexOf('.') + 1);
        return act.equals("killed") || act.startsWith("slain") ? Optional.of("masked_killer") : Optional.empty();
    }

    private static void murmur(ServerPlayer player, String line) {
        player.sendSystemMessage(Component.translatable(MerchantsMod.KEY + "talk." + line)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    /** 遮着脸进店：正经掌柜不做买卖，做偏门生意的不问。 */
    private static boolean covered(ServerPlayer player, MerchantKind kind) {
        return kind.leaning() != Leaning.CROOKED && stranger.test(player);
    }

    /** 开口头一句：遮着脸的请他露脸，别的按品德段招呼。 */
    static void welcome(ServerPlayer player, MerchantKind kind, Verdict verdict) {
        if (covered(player, kind)) {
            murmur(player, "covered");
        } else {
            say(player, kind, "greet." + verdict.band().key);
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
        var talk = talks.getOrDefault(player.getUUID(), new LinkedHashMap<>()).values().stream()
                .filter(open -> open.keeper.toString().equals(choice.session())).findFirst().orElse(null);
        if (talk == null || choice.revision() > talk.step) {
            return Optional.of(Component.translatable(EXPIRED));
        }
        if (talk.gone) {
            return Optional.of(Component.translatable(MerchantsMod.KEY + "gone", talk.name));
        }
        if (choice.revision() < talk.step) {
            return Optional.of(Component.translatable(MerchantsMod.KEY + "requoted"));
        }
        if (!talk.offered.contains(choice.option())) {
            return Optional.of(Component.translatable(EXPIRED));
        }
        var keeper = keeper(player, talk);
        if (keeper == null) {
            // 走开了点一下不算数，也不丢掉谈到一半的：走回柜台前再点照样成立。
            return Optional.of(Component.translatable(MerchantsMod.KEY + "far", talk.name));
        }
        talk.wandered = false;
        // 两次点选之间品德可能变了（刚做了一件事），每一步都重新看一眼。
        var verdict = judge(player, talk.kind, keeper);
        if (!verdict.serves() && !HONOURED.contains(choice.option())) {
            drop(player, talk.keeper);
            welcome(player, talk.kind, verdict);
            return Optional.empty();
        }
        player.sendSystemMessage(Component.translatable(ECHO, label(choice.option())).withStyle(ChatFormatting.GOLD));
        if (MerchantsMod.BENCH.busy(keeper) && !HONOURED.contains(choice.option())) {
            // 谈到一半他接了别人的活：忙完再走近，他重新招呼。
            var seen = greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>());
            seen.remove(visit(keeper));
            seen.add(visit(keeper) + BUSY);
            defer(player, talk.kind, keeper);
            return Optional.empty();
        }
        switch (choice.option()) {
            case TRADE -> visit(player, keeper);
            case PAWN -> value(player, talk, keeper, verdict);
            case PLEDGE -> pledge(player, talk, keeper);
            case REDEEM -> redeem(player, talk, keeper, verdict);
            case RECLAIM -> reclaim(player, talk, keeper, verdict);
            case WHET -> inspect(player, talk, verdict);
            case ENTRUST -> entrust(player, talk, keeper);
            case ORDER, OTHER -> propose(player, talk, verdict);
            case COMMISSION -> commission(player, talk, keeper);
            case COLLECT -> collect(player, talk, keeper, verdict);
            case FETCH -> fetch(player, talk, keeper, verdict);
            case LEAVE -> {
                drop(player, talk.keeper);
                say(player, talk.kind, "leave");
            }
            default -> {
                return Optional.of(Component.translatable(MerchantsMod.KEY + "unavailable"));
            }
        }
        return Optional.empty();
    }

    /** 钱不够说 {@code funds}；找不开零钱说 change；收不下时，满的是掌柜（这笔里的 {@code keeper} 一方）说 full，是客人说 cannot。 */
    private static String refusal(TradeRejected rejected, String funds, TradeRejected.Full keeper) {
        if (rejected.reason() == TradeRejected.Reason.FUNDS) {
            return funds;
        }
        if (rejected.reason() == TradeRejected.Reason.CHANGE) {
            return "change";
        }
        return rejected.full() == keeper ? "full" : "cannot";
    }

    // ---------- 磨刀 ----------

    /** 看手里那把，开个工钱；磨不动的说要回炉。 */
    private void inspect(ServerPlayer player, Talk talk, Verdict verdict) {
        talk.blade = ItemStack.EMPTY;
        var held = player.getMainHandItem();
        var look = SmithBench.look(held);
        if (!look.accepted()) {
            SmithBench.say(player, look.line, held.getHoverName());
            offer(player, talk, WHET, TRADE, LEAVE);
            return;
        }
        boolean reforge = look == SmithBench.Verdict.REFORGE;
        talk.blade = held.copy();
        talk.fee = verdict.ask(talk.kind.smith().orElseThrow().price(reforge));
        SmithBench.say(player, reforge ? "worn_out" : "dull", held.getHoverName());
        player.sendSystemMessage(Component.translatable(MerchantsMod.KEY + "smith.fee", money(talk.fee))
                .withStyle(ChatFormatting.DARK_GRAY));
        offer(player, talk, ENTRUST, TRADE, LEAVE);
    }

    /** 付工钱、交出兵器，铁匠起身去磨。手里换了东西就重新看。 */
    private void entrust(ServerPlayer player, Talk talk, Mob keeper) {
        var held = player.getMainHandItem();
        var shop = TownShops.get(player.level()).shop(keeper.getUUID());
        if (talk.blade.isEmpty() || shop.isEmpty() || !ItemStack.matches(held, talk.blade)) {
            inspect(player, talk, judge(player, talk.kind, keeper));
            return;
        }
        boolean reforge = SmithBench.look(held) == SmithBench.Verdict.REFORGE;
        // 先把兵器拿在手上再结账：结账可能重排背包，结完再去手里取，拿到的未必还是这一把。没成交原样放回。
        // 取和放都认手、不认槽号：从鞘里、背上拿在手里的兵器不在原版快捷栏里，按槽号取走的是别的东西。
        var bag = player.getInventory();
        var blade = bag.removeFromSelected(true /* 整叠 */);
        boolean paid = false;
        var money = CurrencyService.get(player.level().getServer());
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(talk.fee));
            money.settle(operation(player, talk, "whet"), quote);
            paid = true;
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            offer(player, talk, WHET, TRADE, LEAVE);
            return;
        } finally {
            if (!paid) {
                bag.setSelectedItem(blade);
            }
        }
        drop(player, talk.keeper);
        SmithBench.say(player, reforge ? "take_reforge" : "take_whet", blade.getHoverName());
        MerchantsMod.BENCH.begin(player, keeper, shop.get(), talk.kind.smith().orElseThrow(), blade, reforge);
    }

    // ---------- 定打和取货 ----------

    /** 翻到他会打的下一样，报料、工钱和工期。 */
    private void propose(ServerPlayer player, Talk talk, Verdict verdict) {
        var orders = SmithOrders.at(talk.kind.id());
        if (orders.isEmpty()) {
            SmithBench.say(player, "no_orders");
            offer(player, talk, TRADE, LEAVE);
            return;
        }
        // 开着谈的时候数据包可能重读过：按登记名找位置，找不到就从头。
        int shown = -1;
        for (int i = 0; i < orders.size() && talk.order != null; i++) {
            if (orders.get(i).id().equals(talk.order.id())) {
                shown = i;
            }
        }
        talk.order = orders.get((shown + 1) % orders.size());
        talk.wage = verdict.ask(talk.order.wage());
        var bill = talk.order.bill(talk.wage);
        SmithBench.say(player, "propose", talk.order.result().getHoverName());
        smithLine(player, "materials", materials(talk.order));
        smithLine(player, "wage", money(talk.wage), money(bill.deposit()), talk.order.days());
        offer(player, talk, COMMISSION, OTHER, LEAVE);
    }

    private static Component materials(SmithOrder order) {
        MutableComponent list = Component.empty();
        for (var material : order.materials()) {
            if (!list.getSiblings().isEmpty()) {
                list.append(Component.translatable(MerchantsMod.KEY + "smith.and"));
            }
            list.append(Component.translatable(MerchantsMod.KEY + "smith.material",
                    new ItemStack(material.item()).getHoverName(), material.count()));
        }
        return list;
    }

    /** 下定：料齐才收定钱，钱收成了才收料，再写条子。 */
    private void commission(ServerPlayer player, Talk talk, Mob keeper) {
        var order = talk.order;
        var shop = shopKey(player.level(), keeper);
        if (order == null || shop.isEmpty()) {
            SmithBench.say(player, "no_orders");
            offer(player, talk, TRADE, LEAVE);
            return;
        }
        var missing = SmithOrders.missing(player, order);
        if (missing.isPresent()) {
            var lacked = new ItemStack(missing.get().item());
            SmithBench.say(player, lacked.is(SmithBench.SCARCE) ? "scarce" : "missing", lacked.getHoverName());
            offer(player, talk, COMMISSION, OTHER, LEAVE);
            return;
        }
        var bill = order.bill(talk.wage);
        if (!charge(player, talk, keeper, "order", bill.deposit())) {
            offer(player, talk, COMMISSION, OTHER, LEAVE);
            return;
        }
        var taken = SmithOrders.place(player, shop.get(), order, bill.balance());
        if (taken.isEmpty()) {
            refund(player, keeper, bill.deposit());
            SmithBench.say(player, "deposit_back");
            offer(player, talk, COMMISSION, OTHER, LEAVE);
            return;
        }
        var placed = taken.get();
        player.getInventory().placeItemBackInInventory(OrderSlip.write(placed, order.days(), money(bill.balance())));
        SmithBench.say(player, "ordered", order.result().getHoverName());
        SmithOrders.COMMISSIONED.invoker().commissioned(player, keeper, order, placed);
        offer(player, talk, OTHER, COLLECT, TRADE, LEAVE);
    }

    /** 能在这家取的单子：手上条子写着的，和他自己下的；先好的在前。 */
    private static List<SmithOrders.Placed> placed(ServerPlayer player, Mob keeper) {
        var shop = shopKey(player.level(), keeper);
        if (shop.isEmpty()) {
            return List.of();
        }
        var ledger = OrderLedger.get(player.level());
        var found = new ArrayList<>(ledger.owned(shop.get(), player.getUUID()));
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            var slip = player.getInventory().getItem(slot).get(OrderSlip.TYPE);
            if (slip != null) {
                ledger.find(slip.id()).filter(order -> order.shop().equals(shop.get()) && !found.contains(order))
                        .ifPresent(found::add);
            }
        }
        found.sort(Comparator.comparingLong(SmithOrders.Placed::ready)
                .thenComparing(SmithOrders.Placed::id));
        return found;
    }

    private void collect(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        talk.collecting = null;
        var orders = placed(player, keeper);
        if (orders.isEmpty()) {
            SmithBench.say(player, "no_slip");
            offerAfterCollecting(player, talk, keeper, verdict);
            return;
        }
        var order = orders.getFirst();
        long left = order.ready() - SmithOrders.now(player.level());
        if (left > 0) {
            SmithBench.say(player, "not_ready", order.goods().getHoverName());
            smithLine(player, "left", Math.ceilDiv(left, TownShops.DAY));
            offerAfterCollecting(player, talk, keeper, verdict);
            return;
        }
        talk.collecting = order;
        SmithBench.say(player, "ready", order.goods().getHoverName());
        smithLine(player, "balance", money(order.balance()));
        offer(player, talk, FETCH, LEAVE);
    }

    private void fetch(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        var order = talk.collecting;
        talk.collecting = null;
        // 报价到点下之间条子可能给了别人、货可能被人取走，世界时间也可能被拨回去：收钱前照此刻再认一遍。
        if (order == null || !placed(player, keeper).contains(order) || !order.done(SmithOrders.now(player.level()))) {
            collect(player, talk, keeper, verdict);
            return;
        }
        if (order.balance() > 0 && !charge(player, talk, keeper, "fetch", order.balance())) {
            offer(player, talk, COLLECT, LEAVE);
            return;
        }
        if (!SmithOrders.fetch(player, order.id())) {
            if (order.balance() > 0) {
                refund(player, keeper, order.balance());
                SmithBench.say(player, "balance_back", order.goods().getHoverName());
            } else {
                SmithBench.say(player, "no_slip");
            }
            offer(player, talk, COLLECT, LEAVE);
            return;
        }
        ShopDeeds.collected(player, keeper, order);
        discard(player, order.id());
        SmithBench.say(player, "fetched", order.goods().getHoverName());
        offerAfterCollecting(player, talk, keeper, verdict);
    }

    private void offerAfterCollecting(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        boolean more = placed(player, keeper).stream().anyMatch(order -> order.done(SmithOrders.now(player.level())));
        var actions = new ArrayList<Integer>();
        if (more) {
            actions.add(COLLECT);
        }
        if (open(verdict, keeper)) {
            actions.add(ORDER);
            actions.add(TRADE);
        }
        actions.add(LEAVE);
        offer(player, talk, actions.stream().mapToInt(Integer::intValue).toArray());
    }

    /** 取完了收回条子。 */
    private static void discard(ServerPlayer player, UUID order) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            var slip = player.getInventory().getItem(slot).get(OrderSlip.TYPE);
            if (slip != null && slip.id().equals(order)) {
                player.getInventory().setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    /** 只收钱、不过货；没收成时说明缘由。 */
    private static boolean charge(ServerPlayer player, Talk talk, Mob keeper, String act, long price) {
        var money = CurrencyService.get(player.level().getServer());
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(price));
            money.settle(operation(player, talk, act), quote);
            return true;
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            return false;
        }
    }

    /** 收了钱却办不成：原数退回。退不成的记进日志，好照数补给他。 */
    static boolean refund(ServerPlayer player, Mob keeper, long price) {
        var money = CurrencyService.get(player.level().getServer());
        try {
            var quote = money.quote(money.merchant(keeper), money.player(player), copper(price));
            money.settle(UUID.randomUUID(), quote);
            return true;
        } catch (TradeRejected rejected) {
            LoggerFactory.getLogger(MerchantsMod.MOD_ID).error("该退给 {} 的 {} 文没退成（{}），掌柜 {}",
                    player.getScoreboardName(), price, rejected.reason(), keeper.getUUID());
            return false;
        }
    }

    private static Optional<String> shopKey(ServerLevel level, Mob keeper) {
        return TownShops.get(level).shop(keeper.getUUID())
                .map(shop -> PawnLedger.shop(shop.settlement(), shop.kind()));
    }

    private static void smithLine(ServerPlayer player, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(MerchantsMod.KEY + "smith." + suffix, args)
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    // ---------- 当和赎 ----------

    /** 这位掌柜开的是当铺，就是账上的哪一家；路上摆摊的没有铺子，不收当。 */
    private static Optional<String> pawnshop(ServerLevel level, Talk talk, Mob keeper) {
        return talk.kind.pawn().flatMap(rules -> TownShops.get(level).shop(keeper.getUUID()))
                .map(shop -> PawnLedger.shop(shop.settlement(), shop.kind()));
    }

    /** 看手里拿着的那一件，开个当价。 */
    private void value(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        talk.pledge = ItemStack.EMPTY;
        var held = player.getMainHandItem();
        var want = talk.kind.pawn().flatMap(rules -> rules.want(held));
        if (want.isEmpty()) {
            pawnSay(player, held.isEmpty() ? "empty_hand" : "unwanted");
            offer(player, talk, PAWN, TRADE, LEAVE);
            return;
        }
        long loan = verdict.bid(PawnRules.worth(want.get().price(), held.getDamageValue(), held.getMaxDamage()));
        if (ShopGoods.cash(keeper) < loan) {
            say(player, talk.kind, "poor");
            offer(player, talk, TRADE, LEAVE);
            return;
        }
        talk.pledge = held.copyWithCount(1);
        talk.loan = loan;
        pawnSay(player, "appraise", talk.pledge.getHoverName());
        var rules = talk.kind.pawn().orElseThrow();
        line(player, "terms", money(loan), rules.days(), money(PawnRules.cost(loan, rules.interest(), true /* ticketed */)));
        offer(player, talk, PLEDGE, PAWN, LEAVE);
    }

    /**
     * 结算只从随身格收东西。要当的这件正从鞘里、背上拿在手里时，先挪进一格空着的随身格，返回那一格；
     * 本来就在随身格里，或者没有空格，返回 -1。
     */
    private static int layDown(ServerPlayer player, ItemStack goods) {
        if (WornAccessories.selected(player).isEmpty()
                || !ItemStack.matches(player.getMainHandItem().copyWithCount(1), goods)) {
            return -1;
        }
        var bag = player.getInventory();
        // 口袋附属会封住一部分旧格，封住的格结算也不认。
        int free = player.inventoryMenu.slots.stream()
                .filter(slot -> slot.container == bag && slot.getContainerSlot() < Inventory.INVENTORY_SIZE)
                .filter(slot -> !slot.hasItem() && slot.mayPickup(player))
                .mapToInt(Slot::getContainerSlot).min().orElse(-1);
        if (free >= 0) {
            bag.setItem(free, bag.removeFromSelected(false /* 只取一件 */));
        }
        return free;
    }

    /** 当下：钱从钱匣到玩家，原物记进账里，票交到玩家手上。 */
    private void pledge(ServerPlayer player, Talk talk, Mob keeper) {
        var level = player.level();
        var shop = pawnshop(level, talk, keeper);
        var goods = talk.pledge;
        talk.pledge = ItemStack.EMPTY;
        if (shop.isEmpty() || goods.isEmpty()) {
            pawnSay(player, "empty_hand");
            offer(player, talk, PAWN, LEAVE);
            return;
        }
        var money = CurrencyService.get(level.getServer());
        var bag = player.getInventory();
        var held = player.getMainHandItem().copy();
        int laid = layDown(player, goods);
        boolean paid = false;
        try {
            var quote = money.quote(money.merchant(keeper), money.player(player), copper(talk.loan), goods);
            money.settle(operation(player, talk, "pawn"), quote);
            paid = true;
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "poor", TradeRejected.Full.PAYER));
            offer(player, talk, TRADE, LEAVE);
            return;
        } finally {
            if (!paid && laid >= 0) {
                bag.setItem(laid, ItemStack.EMPTY);
                bag.setSelectedItem(held);
            }
        }
        // 结算把东西放进了掌柜背囊；背囊每天清空、死了也清，挪进账里才存得住。
        withdraw(keeper, goods);
        var rules = talk.kind.pawn().orElseThrow();
        var pledge = PawnLedger.get(level).take(shop.get(), player.getUUID(), goods, talk.loan,
                level.getOverworldClockTime() + rules.days() * TownShops.DAY);
        player.getInventory().placeItemBackInInventory(PawnTicket.write(pledge, rules.days(),
                money(PawnRules.cost(talk.loan, rules.interest(), true /* ticketed */))));
        ShopDeeds.pawned(player, keeper, pledge);
        pawnSay(player, "pledged", goods.getHoverName());
        offer(player, talk, PAWN, TRADE, LEAVE);
    }

    /** 身上这家开的票：手里拿着的先看；没有为空。 */
    private static PawnTicket ticket(ServerPlayer player, Talk talk, Mob keeper) {
        var shop = pawnshop(player.level(), talk, keeper);
        return tickets(player).stream().filter(ticket -> shop.filter(ticket.shop()::equals).isPresent())
                .findFirst().orElse(null);
    }

    private static List<PawnTicket> tickets(ServerPlayer player) {
        var found = new ArrayList<PawnTicket>();
        var held = player.getMainHandItem().get(PawnTicket.TYPE);
        if (held != null) {
            found.add(held);
        }
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var ticket = player.getInventory().getItem(slot).get(PawnTicket.TYPE);
            if (ticket != null && !found.contains(ticket)) {
                found.add(ticket);
            }
        }
        return found;
    }

    /** 能赎哪一笔：有票的先认票；没有票，品德好的熟客赎自己当的，先到期的在前。 */
    private static Optional<Claim> claim(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        var level = player.level();
        var shop = pawnshop(level, talk, keeper);
        if (shop.isEmpty()) {
            return Optional.empty();
        }
        var ledger = PawnLedger.get(level);
        long now = level.getOverworldClockTime();
        int interest = talk.kind.pawn().orElseThrow().interest();
        for (var ticket : tickets(player)) {
            var pledge = ledger.find(ticket.id(), now).filter(found -> found.shop().equals(shop.get()));
            if (pledge.isPresent()) {
                return Optional.of(new Claim(pledge.get(), true /* ticketed */,
                        PawnRules.cost(pledge.get().loan(), interest, true /* ticketed */)));
            }
        }
        boolean goodName = verdict.band() == Band.CHIVALROUS || verdict.band() == Band.UPRIGHT;
        // 没票全凭认脸，遮着脸谁也认不出。
        if (stranger.test(player) || !PawnRules.regular(goodName, ledger.visits(shop.get(), player.getUUID()))) {
            return Optional.empty();
        }
        return ledger.owned(shop.get(), player.getUUID(), now).stream().findFirst()
                .map(pledge -> new Claim(pledge, false /* ticketed */,
                        PawnRules.cost(pledge.loan(), interest, false /* ticketed */)));
    }

    private void redeem(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        talk.claim = claim(player, talk, keeper, verdict).orElse(null);
        if (talk.claim == null) {
            pawnSay(player, "expired");
            offerAfterClaim(player, talk, keeper, verdict);
            return;
        }
        pawnSay(player, talk.claim.ticketed() ? "ticket" : "face", talk.claim.pledge().goods().getHoverName());
        long left = talk.claim.pledge().due() - player.level().getOverworldClockTime();
        line(player, "redeem", money(talk.claim.cost()), Math.ceilDiv(left, TownShops.DAY));
        offer(player, talk, RECLAIM, LEAVE);
    }

    private void reclaim(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        var claim = talk.claim;
        talk.claim = null;
        // 报价到点下之间票可能丢了、当期可能过了：照此刻再认一遍，不是同一笔就重新报。
        if (claim == null || !claim(player, talk, keeper, verdict).filter(claim::equals).isPresent()) {
            redeem(player, talk, keeper, verdict);
            return;
        }
        var goods = claim.pledge().goods();
        var money = CurrencyService.get(player.level().getServer());
        // 结算从掌柜背囊里交货：先从账里拿出来放进去，没成交再收回来。
        if (MobInventories.open(keeper).insert(goods.copy()) == 0) {
            say(player, talk.kind, "full");
            offerAfterClaim(player, talk, keeper, verdict);
            return;
        }
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(claim.cost()), goods);
            money.settle(operation(player, talk, "redeem"), quote);
        } catch (TradeRejected rejected) {
            withdraw(keeper, goods);
            if (rejected.reason() == TradeRejected.Reason.FUNDS) {
                pawnSay(player, "short");
            } else {
                say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            }
            offer(player, talk, REDEEM, LEAVE);
            return;
        }
        PawnLedger.get(player.level()).close(claim.pledge().id());
        tear(player, claim.pledge().id());
        ShopDeeds.redeemed(player, keeper, claim.pledge());
        pawnSay(player, "redeemed", goods.getHoverName());
        offerAfterClaim(player, talk, keeper, verdict);
    }

    private void offerAfterClaim(ServerPlayer player, Talk talk, Mob keeper, Verdict verdict) {
        if (open(verdict, keeper)) {
            offer(player, talk, PAWN, TRADE, LEAVE);
        } else {
            offer(player, talk, LEAVE);
        }
    }

    /** 赎完了收回票。 */
    private static void tear(ServerPlayer player, UUID pledge) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            var ticket = player.getInventory().getItem(slot).get(PawnTicket.TYPE);
            if (ticket != null && ticket.id().equals(pledge)) {
                player.getInventory().setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    /** 从掌柜背囊里拿走和 goods 一样的一件。 */
    private static void withdraw(Mob keeper, ItemStack goods) {
        var pack = MobInventories.open(keeper);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (ItemStack.isSameItemSameComponents(pack.peek(slot), goods)) {
                pack.extract(slot, 1);
                return;
            }
        }
        throw new IllegalStateException("掌柜背囊里没有刚过手的东西：" + goods);
    }

    private static UUID operation(ServerPlayer player, Talk talk, String act) {
        var branch = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, act);
        return CurrencyService.operationId(player.getUUID(), talk.deal, branch, 0);
    }

    /** 当铺的话：开当铺的都用这一套，不必每家各写。 */
    private static void pawnSay(ServerPlayer player, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(PAWNING + suffix, args)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    private static void line(ServerPlayer player, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(PAWNING + suffix, args).withStyle(ChatFormatting.DARK_GRAY));
    }

    private static Component money(long copper) {
        return CurrencyMod.catalog().format(copper(copper));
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
    static void say(ServerPlayer player, MerchantKind kind, String suffix, Object... args) {
        player.sendSystemMessage(Component.translatable(kind.key() + suffix, args)
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    /** 新一组按钮：旧按钮随之作废。 */
    private void offer(ServerPlayer player, Talk talk, int... actions) {
        talk.step = ++steps;
        talk.deal = UUID.randomUUID();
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
        var talk = latest(player);
        return talk == null ? -1 : talk.step;
    }

    /** 眼下开出的当价；没在谈当为 0。 */
    long loan(UUID player) {
        var talk = latest(player);
        return talk == null || talk.pledge.isEmpty() ? 0 : talk.loan;
    }

    /** 眼下开出的磨刀工钱；没在谈为 0。 */
    long fee(UUID player) {
        var talk = latest(player);
        return talk == null || talk.blade.isEmpty() ? 0 : talk.fee;
    }

    /** 眼下谈着的定打工钱；没在谈为 0。 */
    long wage(UUID player) {
        var talk = latest(player);
        return talk == null || talk.order == null ? 0 : talk.wage;
    }

    /** 眼下谈着的是哪一样定打；没在谈为空。 */
    Optional<Identifier> proposed(UUID player) {
        return Optional.ofNullable(latest(player)).map(talk -> talk.order).map(SmithOrder::id);
    }

    /** 眼下要赎的那一笔要几文；没在谈赎为 0。 */
    long cost(UUID player) {
        var talk = latest(player);
        return talk == null || talk.claim == null ? 0 : talk.claim.cost();
    }

    /** 眼下这组按钮里有没有这个动作。 */
    boolean offers(UUID player, int action) {
        var talk = latest(player);
        return talk != null && talk.offered.contains(action);
    }

    /** 测试用：替这位客人点下当前这组按钮里的某个动作。 */
    Optional<Component> press(ServerPlayer player, int action) {
        var talk = latest(player.getUUID());
        String session = talk == null ? new UUID(0, 0).toString() : talk.keeper.toString();
        return choose(player, new Selection(session, step(player.getUUID()), action));
    }
}
