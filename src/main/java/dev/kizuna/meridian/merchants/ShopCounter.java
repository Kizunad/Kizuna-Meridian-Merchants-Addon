package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.merchants.api.SmithOrder;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import dev.kizuna.meridian.story.fabric.MerchantStandings;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.slf4j.LoggerFactory;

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
    private static final double WANDER = 8;
    /** 掌柜这么远以内有原版村民，就算在村里，计村子口碑。 */
    static final int VILLAGE = 48;
    private static final int UUID_LENGTH = 36;
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper");
    private static final String ECHO = MerchantsMod.KEY + "echo";
    /** 招呼记录的后缀：来时他手上有活，只说过一声。 */
    private static final String BUSY = "/busy";
    private static final String EXPIRED = MerchantsMod.KEY + "expired";
    private static final Map<Integer, String> LABELS = Map.ofEntries(Map.entry(LOOK, "look"),
            Map.entry(NEXT, "next"), Map.entry(ASK, "ask"), Map.entry(PAY, "pay"), Map.entry(SELL, "sell"),
            Map.entry(HAND, "hand"), Map.entry(LEAVE, "leave"), Map.entry(PAWN, "pawn"), Map.entry(PLEDGE, "pledge"),
            Map.entry(REDEEM, "redeem"), Map.entry(RECLAIM, "reclaim"), Map.entry(WHET, "whet"),
            Map.entry(ENTRUST, "entrust"), Map.entry(ORDER, "order"), Map.entry(OTHER, "other"),
            Map.entry(COMMISSION, "commission"), Map.entry(COLLECT, "collect"), Map.entry(FETCH, "fetch"));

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
        /** 这组按钮要成的那笔交易的号。流水账跨重启留着，号里不能有重启就归零的数；世界时间也会随回档倒回去。 */
        UUID deal;
        /** 眼下这组按钮里有哪些动作；不在里头的点选不认。 */
        Set<Integer> offered = Set.of();
        int lot = -1;
        long price;
        ShopGoods.Offer offer;
        long bid;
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

        Talk(UUID keeper, MerchantKind kind) {
            this.keeper = keeper;
            this.kind = kind;
        }
    }

    /** 正要赎的那一笔；ticketed 是凭票，不凭票的是掌柜认得这张脸。 */
    private record Claim(PawnLedger.Pledge pledge, boolean ticketed, long cost) { }

    private final Map<UUID, Talk> talks = new HashMap<>();
    private long steps = 1;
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

    /** 搭话：掌柜按玩家的品德段招呼一句，称呼和语气都在这一句里。不做生意的说完就不再给按钮。 */
    void greet(ServerPlayer player, Mob keeper) {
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
        say(player, kind.get(), "greet." + verdict.band().key);
        talks.remove(player.getUUID());
        var talk = new Talk(keeper.getUUID(), kind.get());
        boolean owed = claim(player, talk, keeper, verdict).isPresent();
        boolean ordered = !placed(player, keeper).isEmpty();
        if (!verdict.serves()) {
            if (owed || ordered) {
                talks.put(player.getUUID(), talk);
                if (owed) {
                    pawnSay(player, "honour");
                } else {
                    SmithBench.say(player, "honour");
                }
                offer(player, talk, owed ? REDEEM : COLLECT, LEAVE);
            }
            return;
        }
        talks.put(player.getUUID(), talk);
        var actions = new ArrayList<Integer>(List.of(LOOK));
        if (!kind.get().buys().isEmpty()) {
            actions.add(SELL);
        }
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
        actions.add(LEAVE);
        offer(player, talk, actions.stream().mapToInt(Integer::intValue).toArray());
    }

    /** 手上有别人的活：买卖等他回了柜台再谈，赎当、取定货照办。 */
    private void defer(ServerPlayer player, MerchantKind kind, Mob keeper) {
        SmithBench.say(player, "busy");
        talks.remove(player.getUUID());
        var talk = new Talk(keeper.getUUID(), kind);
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
        talks.put(player.getUUID(), talk);
        offer(player, talk, actions.stream().mapToInt(Integer::intValue).toArray());
    }

    /** 眼下能不能谈新买卖：肯做他生意，手上又没活。 */
    private static boolean open(Verdict verdict, Mob keeper) {
        return verdict.serves() && !MerchantsMod.BENCH.busy(keeper);
    }

    /** 这名玩家是不是正和他谈着。 */
    boolean talking(ServerPlayer player, Mob keeper) {
        var talk = talks.get(player.getUUID());
        return talk != null && talk.keeper.equals(keeper.getUUID()) && keeper(player, talk) != null;
    }

    /** 掌柜先走了：旧按钮作废。 */
    void leave(ServerPlayer player) {
        talks.remove(player.getUUID());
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
        if (!verdict.serves() && !HONOURED.contains(choice.option())) {
            talks.remove(player.getUUID());
            say(player, talk.kind, "greet." + verdict.band().key);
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
            case LOOK, NEXT -> browse(player, talk, keeper);
            case ASK -> ask(player, talk, keeper, verdict);
            case PAY -> pay(player, talk, keeper);
            case SELL -> appraise(player, talk, keeper, verdict);
            case HAND -> hand(player, talk, keeper);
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
        say(player, talk.kind, "show", named(shown.lot().bundle()), shown.left());
        offer(player, talk, ASK, NEXT, LEAVE);
    }

    /** 单件只报名字，成包的带上件数。 */
    private static Component named(ItemStack goods) {
        return goods.getCount() == 1 ? goods.getHoverName()
                : Component.translatable(MerchantsMod.KEY + "bundle", goods.getHoverName(), goods.getCount());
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
        say(player, talk.kind, "quote." + verdict.tone().key, named(ware.get().lot().bundle()));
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
        var goods = ware.get().lot().bundle();
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(talk.price), goods);
            money.settle(operation(player, talk, "buy"), quote);
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        // 成交以后从头翻：「看下一件」先拿出还剩的第一样。
        talk.price = 0;
        talk.lot = -1;
        say(player, talk.kind, "sold", named(goods));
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
        var goods = talk.offer.goods();
        talk.offer = null;
        try {
            var quote = money.quote(money.merchant(keeper), money.player(player), copper(talk.bid), goods);
            money.settle(operation(player, talk, "sell"), quote);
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

    // ---------- 磨刀 ----------

    /** 看手里那把，开个工钱；磨不动的说要回炉。 */
    private void inspect(ServerPlayer player, Talk talk, Verdict verdict) {
        talk.blade = ItemStack.EMPTY;
        var held = player.getMainHandItem();
        var look = SmithBench.look(held);
        if (!look.accepted()) {
            SmithBench.say(player, look.line, held.getHoverName());
            offer(player, talk, WHET, LOOK, LEAVE);
            return;
        }
        boolean reforge = look == SmithBench.Verdict.REFORGE;
        talk.blade = held.copy();
        talk.fee = verdict.ask(talk.kind.smith().orElseThrow().price(reforge));
        SmithBench.say(player, reforge ? "worn_out" : "dull", held.getHoverName());
        player.sendSystemMessage(Component.translatable(MerchantsMod.KEY + "smith.fee", money(talk.fee))
                .withStyle(ChatFormatting.DARK_GRAY));
        offer(player, talk, ENTRUST, LOOK, LEAVE);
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
        var money = CurrencyService.get(player.level().getServer());
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(talk.fee));
            money.settle(operation(player, talk, "whet"), quote);
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "broke", TradeRejected.Full.PAYEE));
            offer(player, talk, WHET, LOOK, LEAVE);
            return;
        }
        // 结账可能重排背包，再取一次手里那把。
        var blade = player.getMainHandItem().copy();
        player.getInventory().setItem(player.getInventory().getSelectedSlot(), ItemStack.EMPTY);
        talks.remove(player.getUUID());
        SmithBench.say(player, reforge ? "take_reforge" : "take_whet", blade.getHoverName());
        MerchantsMod.BENCH.begin(player, keeper, shop.get(), talk.kind.smith().orElseThrow(), blade, reforge);
    }

    // ---------- 定打和取货 ----------

    /** 翻到他会打的下一样，报料、工钱和工期。 */
    private void propose(ServerPlayer player, Talk talk, Verdict verdict) {
        var orders = SmithOrders.at(talk.kind.id());
        if (orders.isEmpty()) {
            SmithBench.say(player, "no_orders");
            offer(player, talk, LOOK, LEAVE);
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
            offer(player, talk, LOOK, LEAVE);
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
        offer(player, talk, OTHER, COLLECT, LOOK, LEAVE);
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
            actions.add(LOOK);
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
            offer(player, talk, PAWN, LOOK, LEAVE);
            return;
        }
        long loan = verdict.bid(PawnRules.worth(want.get().price(), held.getDamageValue(), held.getMaxDamage()));
        if (ShopGoods.cash(keeper) < loan) {
            say(player, talk.kind, "poor");
            offer(player, talk, LOOK, LEAVE);
            return;
        }
        talk.pledge = held.copyWithCount(1);
        talk.loan = loan;
        pawnSay(player, "appraise", talk.pledge.getHoverName());
        var rules = talk.kind.pawn().orElseThrow();
        line(player, "terms", money(loan), rules.days(), money(PawnRules.cost(loan, rules.interest(), true /* ticketed */)));
        offer(player, talk, PLEDGE, PAWN, LEAVE);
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
        try {
            var quote = money.quote(money.merchant(keeper), money.player(player), copper(talk.loan), goods);
            money.settle(operation(player, talk, "pawn"), quote);
        } catch (TradeRejected rejected) {
            say(player, talk.kind, refusal(rejected, "poor", TradeRejected.Full.PAYER));
            offer(player, talk, LOOK, LEAVE);
            return;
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
        offer(player, talk, PAWN, LOOK, LEAVE);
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
        if (!PawnRules.regular(goodName, ledger.visits(shop.get(), player.getUUID()))) {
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
            offer(player, talk, PAWN, LOOK, LEAVE);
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

    /** 眼下开出的当价；没在谈当为 0。 */
    long loan(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.pledge.isEmpty() ? 0 : talk.loan;
    }

    /** 眼下开出的磨刀工钱；没在谈为 0。 */
    long fee(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.blade.isEmpty() ? 0 : talk.fee;
    }

    /** 眼下谈着的定打工钱；没在谈为 0。 */
    long wage(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.order == null ? 0 : talk.wage;
    }

    /** 眼下谈着的是哪一样定打；没在谈为空。 */
    Optional<Identifier> proposed(UUID player) {
        return Optional.ofNullable(talks.get(player)).map(talk -> talk.order).map(SmithOrder::id);
    }

    /** 眼下要赎的那一笔要几文；没在谈赎为 0。 */
    long cost(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.claim == null ? 0 : talk.claim.cost();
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
