package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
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

    private ShopGoods() { }

    /** 今天摆出的一样货：在货单摊开后的序号、样子（件数是今天摆的件数）和底价。 */
    record Lot(int index, ItemStack stack, int price) { }

    /** 摆着的一样货此刻还剩几件（背囊里同样的东西有几件）。 */
    record Listed(Lot lot, int left) { }

    /** 今天摆哪几样：货单摊开以后超过每日样数的，按商人和日子定的次序抽，抽中的按货单原顺序排。 */
    static List<Lot> today(MerchantKind kind, UUID merchant, long day) {
        var all = new ArrayList<Lot>();
        for (var ware : kind.wares()) {
            for (var stack : ware.expand()) {
                all.add(new Lot(all.size(), stack, ware.price()));
            }
        }
        if (all.size() <= kind.daily()) {
            return all;
        }
        var shuffled = new ArrayList<>(all);
        long seed = merchant.getMostSignificantBits() ^ merchant.getLeastSignificantBits() ^ day * DAY_SALT;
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

    /** 今天摆的货和各剩几件。 */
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
            listed.add(new Listed(lot, Math.min(left, lot.stack().getCount())));
        }
        return listed;
    }

    /** 钱匣里还有几文铜钱。 */
    static int cash(Mob keeper) {
        var cash = BuiltInRegistries.ITEM.getOptional(COPPER_CASH).orElseThrow();
        return MobInventories.open(keeper).snapshot().stream().filter(stack -> stack.is(cash))
                .mapToInt(ItemStack::getCount).sum();
    }

    /** 玩家要卖的：包里第一件这位商人收的东西（一件），和它是收货单的哪一项。 */
    record Offer(ItemStack goods, MerchantKind.Want want) { }

    static Optional<Offer> offer(ServerPlayer player, MerchantKind kind) {
        var bag = player.getInventory();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = bag.getItem(slot);
            for (var want : kind.buys()) {
                if (want.wants(stack)) {
                    return Optional.of(new Offer(stack.copyWithCount(1), want));
                }
            }
        }
        return Optional.empty();
    }
}
