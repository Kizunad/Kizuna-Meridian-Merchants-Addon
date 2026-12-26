package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.currency.MerchantOffers;
import dev.kizuna.meridian.currency.Stall;
import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * 一位客人眼前的一张交易界面：今天摆的货卖几文、他身上哪些东西掌柜肯收、各出几文，都是按声望算好的实价。
 * 钱货、找零、提示由货币仓的交易窗办；价钱随品德变，每回看货、成交前重算。
 */
final class ShopDesk {
    private final Mob keeper;
    private final MerchantKind kind;
    private final long day;
    /** 看着看着不做他生意了，或者隔了一日货换过了：收窗。 */
    private boolean closed;

    private ShopDesk(Mob keeper, MerchantKind kind, long day) {
        this.keeper = keeper;
        this.kind = kind;
        this.day = day;
    }

    /** 打开界面；离得太远、人已经不在了就不开，返回假。 */
    static boolean open(ServerPlayer player, Mob keeper, MerchantKind kind, Component greeting,
                        List<Stall.Service> services) {
        var desk = new ShopDesk(keeper, kind, TownShops.day(player.level()));
        var live = new Stall.Live(ShopCounter.WANDER, desk::wares);
        var stall = Stall.live(keeper.getUUID(), keeper, live, (viewer, actor) -> !desk.closed
                && !MerchantsMod.BENCH.busy(keeper) && !HumanoidReactions.busy(keeper))
                .with(new Stall.Counter(services, Optional.of(Component.translatable(kind.key() + "change"))));
        try {
            TradeCounter.open(player, stall, greeting);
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
        for (var lot : ShopGoods.today(kind, keeper.getUUID(), day)) {
            lines.add(new MerchantOffers.Line(row("ware/" + lot.index()), MerchantOffers.Page.BUY, lot.bundle(),
                    ShopCounter.copper(verdict.ask(lot.price())), lot.stack().getCount() / lot.pack()));
        }
        for (var offer : ShopGoods.offers(player, kind)) {
            var goods = offer.goods();
            // 行号跟着东西走，不跟格子走：客人整理背包、卖掉几件，选中的还是这一样。
            var item = BuiltInRegistries.ITEM.getKey(goods.getItem());
            var id = row("buys/" + item.getNamespace() + "/" + item.getPath() + "/"
                    + Integer.toHexString(ItemStack.hashItemAndComponents(goods)));
            lines.add(new MerchantOffers.Line(id, MerchantOffers.Page.SELL, goods,
                    ShopCounter.copper(verdict.bid(offer.want().price())), Inventory.INVENTORY_SIZE * goods.getMaxStackSize()));
        }
        return lines;
    }

    private static Identifier row(String path) {
        return Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, path);
    }
}
