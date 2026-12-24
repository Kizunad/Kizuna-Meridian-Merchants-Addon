package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.Price;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.fabric.MerchantStandings;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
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
    static final int PAWN = 8;
    static final int PLEDGE = 9;
    static final int REDEEM = 10;
    static final int RECLAIM = 11;
    /** 不做你生意的当铺也认账：只剩赎当这几样能点。 */
    private static final Set<Integer> HONOURED = Set.of(REDEEM, RECLAIM, LEAVE);
    private static final String PAWNING = MerchantsMod.KEY + "pawn.";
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
    private static final Map<Integer, String> LABELS = Map.ofEntries(Map.entry(LOOK, "look"),
            Map.entry(NEXT, "next"), Map.entry(ASK, "ask"), Map.entry(PAY, "pay"), Map.entry(SELL, "sell"),
            Map.entry(HAND, "hand"), Map.entry(LEAVE, "leave"), Map.entry(PAWN, "pawn"), Map.entry(PLEDGE, "pledge"),
            Map.entry(REDEEM, "redeem"), Map.entry(RECLAIM, "reclaim"));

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
        /** 正谈着当的那一件和当价。 */
        ItemStack pledge = ItemStack.EMPTY;
        long loan;
        Claim claim;

        Talk(UUID keeper, MerchantKind kind) {
            this.keeper = keeper;
            this.kind = kind;
        }
    }

    /** 正要赎的那一笔；ticketed 是凭票，不凭票的是掌柜认得这张脸。 */
    private record Claim(PawnLedger.Pledge pledge, boolean ticketed, long cost) { }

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
        var talk = new Talk(keeper.getUUID(), kind.get());
        boolean owed = claim(player, talk, keeper, verdict).isPresent();
        if (!verdict.serves()) {
            if (owed) {
                talks.put(player.getUUID(), talk);
                pawnSay(player, "honour");
                offer(player, talk, REDEEM, LEAVE);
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
        // 手里有这家的票（哪怕过了期）就能拿出来问。
        if (owed || ticket(player, talk, keeper) != null) {
            actions.add(REDEEM);
        }
        actions.add(LEAVE);
        offer(player, talk, actions.stream().mapToInt(Integer::intValue).toArray());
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
            money.settle(operation(player, talk, keeper, "pawn"), quote);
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
            offerAfterClaim(player, talk, verdict);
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
            offerAfterClaim(player, talk, verdict);
            return;
        }
        try {
            var quote = money.quote(money.player(player), money.merchant(keeper), copper(claim.cost()), goods);
            money.settle(operation(player, talk, keeper, "redeem"), quote);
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
        pawnSay(player, "redeemed", goods.getHoverName());
        offerAfterClaim(player, talk, verdict);
    }

    private void offerAfterClaim(ServerPlayer player, Talk talk, Verdict verdict) {
        if (verdict.serves()) {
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

    private static UUID operation(ServerPlayer player, Talk talk, Mob keeper, String act) {
        var branch = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, act + "/" + TownShops.day(player.level()));
        return CurrencyService.operationId(player.getUUID(), keeper.getUUID(), branch, (int) talk.step);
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

    /** 眼下开出的当价；没在谈当为 0。 */
    long loan(UUID player) {
        var talk = talks.get(player);
        return talk == null || talk.pledge.isEmpty() ? 0 : talk.loan;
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
