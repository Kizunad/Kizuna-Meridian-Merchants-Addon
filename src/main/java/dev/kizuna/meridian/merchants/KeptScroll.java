package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.story.fabric.MiddleJiaoGift;
import java.util.OptionalInt;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 书铺给人留的中焦残卷：进真炁就差这一卷的客人（{@link MiddleJiaoGift#due}），来买书时货单末尾多一行，别的客人看不见。
 * 不占货架的每日样数，也不看当天摆了什么：哪天来、哪家书铺都有。
 */
final class KeptScroll {
    /** 卖功法卷的铺子就是书铺，价钱跟架上的功法卷一样。 */
    private static final TagKey<Item> MANUALS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "wares/books/manuals"));

    private KeptScroll() { }

    static ItemStack stack() {
        return new ItemStack(BuiltInRegistries.ITEM.getOptional(MiddleJiaoGift.SCROLL).orElseThrow());
    }

    /** 这家给这位客人留着的那一卷底价几文；不是书铺，或者他眼下用不着，就为空。 */
    static OptionalInt price(ServerPlayer player, MerchantKind kind) {
        var manuals = kind.wares().stream()
                .filter(ware -> ware.source() instanceof MerchantKind.Tagged tagged && tagged.tag().equals(MANUALS))
                .mapToInt(MerchantKind.Ware::price).findFirst();
        return manuals.isPresent() && MiddleJiaoGift.due(player) ? manuals : OptionalInt.empty();
    }

    /** 开窗前备好实物：背囊里没有就添一卷。让别的客人先买走了，重新开窗又有。 */
    static void prepare(ServerPlayer player, Mob keeper, MerchantKind kind) {
        if (price(player, kind).isEmpty()) {
            return;
        }
        var bag = MobInventories.open(keeper);
        if (bag.snapshot().stream().noneMatch(stack -> ItemStack.isSameItemSameComponents(stack, stack()))) {
            bag.insert(stack());
        }
    }
}
