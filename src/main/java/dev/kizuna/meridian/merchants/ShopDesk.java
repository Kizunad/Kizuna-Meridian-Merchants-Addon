package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.MerchantOffers;
import dev.kizuna.meridian.currency.Stall;
import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.merchants.api.KeeperMoods;
import dev.kizuna.meridian.story.server.MerchantStanding.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * 一位客人眼前的一张交易界面：今天摆的货卖几文、他身上哪些东西掌柜肯收、各出几文，都是按声望算好的实价。
 * 钱货、找零、提示由货币仓的交易窗办；价钱随品德变，每回看货、成交前重算。
 */
final class ShopDesk implements Stall.Haggle {
    private final ServerPlayer player;
    private final Mob keeper;
    private final MerchantKind kind;
    private final long day;
    /** 看着看着不做他生意了，或者隔了一日货换过了：收窗。 */
    private boolean closed;

    private ShopDesk(ServerPlayer player, Mob keeper, MerchantKind kind, long day) {
        this.player = player;
        this.keeper = keeper;
        this.kind = kind;
        this.day = day;
    }

    /** 打开界面；离得太远、人已经不在了就不开，返回假。 */
    static boolean open(ServerPlayer player, Mob keeper, MerchantKind kind, Component greeting,
                        List<Stall.Service> services) {
        var desk = new ShopDesk(player, keeper, kind, TownShops.day(player.level()));
        var live = new Stall.Live(ShopCounter.WANDER, desk::wares);
        var stall = Stall.live(keeper.getUUID(), keeper, live, (viewer, actor) -> !desk.closed
                && !MerchantsMod.BENCH.busy(keeper) && !HumanoidReactions.busy(keeper))
                .with(new Stall.Counter(services, Optional.of(Component.translatable(kind.key() + "change")),
                        desk::remark, Optional.of(desk)).buying(desk.buying(player)));
        var said = greeting;
        if (KeeperMoods.readable(player)) {
            var mood = Haggling.today(keeper, desk.day).mood();
            said = greeting.copy().append(" ").append(Haggling.line(kind, "mood", mood.getSerializedName(), keeper, desk.day));
        }
        KeptScroll.prepare(player, keeper, kind);
        try {
            TradeCounter.open(player, stall, said);
            return true;
        } catch (TradeRejected away) {
            return false;
        }
    }

    private List<MerchantOffers.Line> wares(ServerPlayer player) {
        if (closed) {
            return List.of();
        }
        var verdict = ShopCounter.judge(player, kind, keeper);
        if (!verdict.serves() || TownShops.day(player.level()) != day) {
            closed = true;
            if (!verdict.serves()) {
                ShopCounter.say(player, kind, "greet." + verdict.band().key);
            }
            return List.of();
        }
        var lines = new ArrayList<MerchantOffers.Line>();
        var haggled = Haggling.today(keeper, day);
        for (var lot : ShopGoods.today(kind, keeper.getUUID(), day)) {
            var outcome = haggled.outcome(player.getUUID(), lot.index());
            boolean barred = outcome.equals(Optional.of(Haggling.Outcome.BLOWN));
            lines.add(new MerchantOffers.Line(row("ware/" + lot.index()), MerchantOffers.Page.BUY, lot.bundle(),
                    ShopCounter.copper(ask(verdict, lot, outcome)), barred ? 0 : lot.stack().getCount() / lot.pack()));
        }
        KeptScroll.price(player, kind).ifPresent(price -> lines.add(new MerchantOffers.Line(row("kept/middle_jiao"),
                MerchantOffers.Page.BUY, KeptScroll.stack(), ShopCounter.copper(verdict.ask(price)), 1)));
        for (var offer : ShopGoods.offers(player, kind)) {
            var goods = offer.goods();
            // 行号跟着东西走，不跟格子走：客人整理背包、卖掉几件，选中的还是这一样。
            var item = BuiltInRegistries.ITEM.getKey(goods.getItem());
            var id = row("buys/" + item.getNamespace() + "/" + item.getPath() + "/"
                    + Integer.toHexString(ItemStack.hashItemAndComponents(goods)));
            lines.add(new MerchantOffers.Line(id, MerchantOffers.Page.SELL, goods,
                    ShopCounter.copper(bid(verdict, offer.want(), goods)), ShopGoods.room(keeper, kind, day, offer)));
        }
        return lines;
    }

    /** 这一份收几文；讲成了便宜一截，但不低过他自己收这件东西的价，免得倒手赚他的钱。 */
    private long ask(Verdict verdict, ShopGoods.Lot lot, Optional<Haggling.Outcome> outcome) {
        long ask = verdict.ask(lot.price());
        if (!outcome.equals(Optional.of(Haggling.Outcome.WON))) {
            return ask;
        }
        long floor = kind.want(lot.stack())
                .map(want -> verdict.bid(want.price()) * lot.pack()).orElse(0L);
        return Math.min(ask, Math.max(floor, Haggling.cut(ask)));
    }

    private Optional<ShopGoods.Lot> lot(ItemStack goods) {
        return ShopGoods.today(kind, keeper.getUUID(), day).stream()
                .filter(lot -> ItemStack.isSameItemSameComponents(lot.stack(), goods)).findFirst();
    }

    private Optional<Haggling.Outcome> haggled(ItemStack goods) {
        return lot(goods).flatMap(lot -> Haggling.today(keeper, day).outcome(player.getUUID(), lot.index()));
    }

    /** 一件一天讲一次；讲下来也便宜不了的（只值一文）不摆按钮。 */
    @Override
    public boolean open(ItemStack goods) {
        var verdict = ShopCounter.judge(player, kind, keeper);
        return verdict.serves() && haggled(goods).isEmpty() && lot(goods).filter(lot ->
                ask(verdict, lot, Optional.of(Haggling.Outcome.WON)) < verdict.ask(lot.price())).isPresent();
    }

    @Override
    public Component ask(ItemStack goods) {
        var outcome = Haggling.ask(keeper, day, player.getUUID(), lot(goods).orElseThrow().index(),
                ShopCounter.judge(player, kind, keeper).tone());
        return Haggling.line(kind, "haggle", outcome.getSerializedName(), keeper, day);
    }

    /** 收这一件给几文：磨损过的先折价，再看声望。 */
    private long bid(Verdict verdict, MerchantKind.Want want, ItemStack goods) {
        return verdict.bid(kind.worth(want, goods));
    }

    /** 收客人东西时的几句话：磨损过半的为什么是这个价；贵货付不出时指他去别处；不收的、今天收够了的说一声。收下的稀罕货记一笔。 */
    private Stall.Buying buying(ServerPlayer player) {
        return new Stall.Buying() {
            @Override
            public Optional<Component> note(ItemStack goods) {
                return kind.secondhand().flatMap(rules -> rules.worn(goods))
                        .map(group -> Component.translatable(kind.key() + "worn." + group));
            }

            @Override
            public Optional<Component> noFunds(ItemStack goods) {
                var verdict = ShopCounter.judge(player, kind, keeper);
                if (!verdict.serves()) {
                    return Optional.empty();
                }
                return kind.want(goods)
                        .filter(want -> kind.sendsOn(want, goods, bid(verdict, want, goods)))
                        .map(want -> Component.translatable(kind.key() + "beyond"));
            }

            @Override
            public Optional<Component> declines(ItemStack goods) {
                return kind.want(goods)
                        .filter(want -> ShopGoods.room(keeper, kind, day, new ShopGoods.Offer(goods, want)) == 0)
                        .map(want -> Component.translatable(kind.key() + (want.refused() ? "refuse" : "enough")));
            }

            @Override
            public void bought(ItemStack goods) {
                if (goods.is(ShopDeeds.TALKED_ABOUT)) {
                    ShopDeeds.sold(player, keeper, kind, goods);
                }
            }
        };
    }

    /** 客人点到这件货时说的话。同一天同一样货总是同一句，隔天、换一样再换。 */
    private Optional<Component> remark(ItemStack goods) {
        if (haggled(goods).equals(Optional.of(Haggling.Outcome.BLOWN))) {
            return Optional.of(Haggling.line(kind, "haggle", "barred", keeper, day));
        }
        var item = BuiltInRegistries.ITEM.getKey(goods.getItem());
        int line = 1 + Math.floorMod((item + "/" + day).hashCode(), MerchantKind.Remark.LINES);
        return kind.remark(goods).map(group -> Component.translatable(kind.key() + "remark." + group + "." + line));
    }

    private static Identifier row(String path) {
        return Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, path);
    }
}
