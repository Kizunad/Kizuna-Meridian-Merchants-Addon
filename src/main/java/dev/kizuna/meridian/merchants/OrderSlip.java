package dev.kizuna.meridian.merchants;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.merchants.api.SmithOrders.Placed;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

/**
 * 铁匠给的取货条子：认条子上的号，谁拿着都能去取；条子丢了，下定的本人照样取得到。
 *
 * @param id 哪一单
 * @param shop 哪家铺子开的
 */
record OrderSlip(UUID id, String shop) {
    private static final Codec<OrderSlip> CODEC = RecordCodecBuilder.create(b -> b.group(
            UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(OrderSlip::id),
            Codec.STRING.fieldOf("shop").forGetter(OrderSlip::shop)).apply(b, OrderSlip::new));
    private static final Identifier ID = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "order_slip");
    static final DataComponentType<OrderSlip> TYPE = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, ID,
            DataComponentType.<OrderSlip>builder().persistent(CODEC).build());
    static final Item ITEM = item();
    private static final String LORE = "item." + MerchantsMod.MOD_ID + ".order_slip.";

    private static Item item() {
        var key = ResourceKey.create(Registries.ITEM, ID);
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key).stacksTo(1)));
    }

    static void register() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:op_blocks"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> output.accept(ITEM));
    }

    static ItemStack write(Placed order, int days, Component balance) {
        var slip = new ItemStack(ITEM);
        slip.set(TYPE, new OrderSlip(order.id(), order.shop()));
        slip.set(DataComponents.LORE, new ItemLore(List.of(
                line("goods", order.goods().getHoverName()), line("term", days), line("balance", balance))));
        return slip;
    }

    private static Component line(String key, Object word) {
        return Component.translatable(LORE + key, word)
                .withStyle(style -> style.withItalic(false).withColor(ChatFormatting.GRAY));
    }
}
