package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * 铺子里的货：每个游戏日开张时从货单里摆出几样、限量；当天卖完就没了，第二天补。
 *
 * <p>货放在商人的随身背囊里（真实物品，Currency 结算时从背囊里交给玩家）。今天摆哪几样只由商人、日子定，
 * 不另存：重进世界同一天看到的还是这几样、这个价。开张时把背囊清空重摆，前一天收进来的货也一并收走。
 */
final class ShopGoods {
    static final Identifier COPPER_CASH = Identifier.parse("meridian_currency:copper_cash");
    /** 种子里拌进日子用的常数，让相邻两天的抽法差得开。 */
    private static final long DAY_SALT = 0x9E3779B97F4A7C15L;

    /** 各项限样时另起一个种子，免得和整张货单的抽法同步。 */
    private static final long ENTRY_SALT = 0xC2B2AE3D27D4EB4FL;

    private ShopGoods() { }

    /** 今天摆出的一样货：在货单摊开后的序号、样子（件数是今天摆的总件数）、一份的底价和一份几件。 */
    record Lot(int index, ItemStack stack, int price, int pack) {
        /** 客人买一份拿到手的。 */
        ItemStack bundle() {
            return stack.copyWithCount(pack);
        }
    }

    /** 摆着的一样货此刻还剩几份（背囊里同样的东西够凑几份）。 */
    record Listed(Lot lot, int left) { }

    /** 今天摆哪几样：写了 {@code pick} 的那一项先抽出那么多样；货单摊开以后超过每日样数的，按商人和日子定的次序抽，抽中的按货单原顺序排。 */
    static List<Lot> today(MerchantKind kind, UUID merchant, long day) {
        long seed = merchant.getMostSignificantBits() ^ merchant.getLeastSignificantBits() ^ day * DAY_SALT;
        var all = new ArrayList<Lot>();
        // 序号照整张货单摊开来数，限了样数的那几项少摆几样，别的货序号不变。
        int index = 0;
        for (int entry = 0; entry < kind.wares().size(); entry++) {
            var ware = kind.wares().get(entry);
            var lots = new ArrayList<Lot>();
            for (var stack : ware.expand()) {
                lots.add(new Lot(index++, stack, ware.price(), ware.pack()));
            }
            if (lots.size() > ware.pick()) {
                Collections.shuffle(lots, new Random(seed + (entry + 1) * ENTRY_SALT));
                lots.subList(ware.pick(), lots.size()).clear();
            }
            all.addAll(lots);
        }
        all.sort(Comparator.comparingInt(Lot::index));
        if (all.size() <= kind.daily()) {
            return all;
        }
        var shuffled = new ArrayList<>(all);
        Collections.shuffle(shuffled, new Random(seed));
        var picked = new ArrayList<>(shuffled.subList(0, kind.daily()));
        picked.sort(Comparator.comparingInt(Lot::index));
        return picked;
    }

    /** 开张：清空背囊，摆上今天的货，钱匣补到登记的文数。 */
    static void restock(Mob keeper, MerchantKind kind, long day) {
        var bag = MobInventories.open(keeper);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            bag.extract(slot, Integer.MAX_VALUE);
        }
        for (var lot : today(kind, keeper.getUUID(), day)) {
            bag.insert(lot.stack().copy());
        }
        var cash = BuiltInRegistries.ITEM.getOptional(COPPER_CASH).orElseThrow();
        int left = kind.till();
        while (left > 0) {
            int count = Math.min(left, new ItemStack(cash).getMaxStackSize());
            if (bag.insert(new ItemStack(cash, count)) == 0) {
                break;
            }
            left -= count;
        }
    }

    /** 今天摆的货和各剩几份。 */
    static List<Listed> listed(Mob keeper, MerchantKind kind, long day) {
        var contents = MobInventories.open(keeper).snapshot();
        var listed = new ArrayList<Listed>();
        for (var lot : today(kind, keeper.getUUID(), day)) {
            int left = 0;
            for (var stack : contents) {
                if (ItemStack.isSameItemSameComponents(stack, lot.stack())) {
                    left += stack.getCount();
                }
            }
            listed.add(new Listed(lot, Math.min(left, lot.stack().getCount()) / lot.pack()));
        }
        return listed;
    }

    /** 钱匣里还有几文铜钱。 */
    static int cash(Mob keeper) {
        var cash = BuiltInRegistries.ITEM.getOptional(COPPER_CASH).orElseThrow();
        return MobInventories.open(keeper).snapshot().stream().filter(stack -> stack.is(cash))
                .mapToInt(ItemStack::getCount).sum();
    }

    /** 玩家能卖的一样东西（一件）和它是收货单的哪一项。 */
    record Offer(ItemStack goods, MerchantKind.Want want) { }

    /** 玩家身上这位商人肯收的，每样一条，按格子先后排；带的组件不同（磨损、附魔）算不同的东西。 */
    static List<Offer> offers(ServerPlayer player, MerchantKind kind) {
        var bag = player.getInventory();
        var found = new ArrayList<Offer>();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = bag.getItem(slot);
            if (found.stream().anyMatch(offer -> ItemStack.isSameItemSameComponents(offer.goods(), stack))) {
                continue;
            }
            kind.buys().stream().filter(want -> want.wants(stack)).findFirst()
                    .ifPresent(want -> found.add(new Offer(stack.copyWithCount(1), want)));
        }
        return found;
    }
}
