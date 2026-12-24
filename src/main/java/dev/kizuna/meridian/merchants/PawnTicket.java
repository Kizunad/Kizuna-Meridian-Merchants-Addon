package dev.kizuna.meridian.merchants;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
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
 * 一张当票：认的是票上的号，当掉的原物存在 {@link PawnLedger} 里，票丢了东西还在铺子。谁拿着票都能赎。
 *
 * @param id 当的是哪一笔
 * @param shop 哪家铺子开的
 */
record PawnTicket(UUID id, String shop) {
    private static final Codec<PawnTicket> CODEC = RecordCodecBuilder.create(b -> b.group(
            UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(PawnTicket::id),
            Codec.STRING.fieldOf("shop").forGetter(PawnTicket::shop)).apply(b, PawnTicket::new));
    private static final Identifier ID = Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "pawn_ticket");
    static final DataComponentType<PawnTicket> TYPE = Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE, ID,
            DataComponentType.<PawnTicket>builder().persistent(CODEC).build());
    static final Item ITEM = item();
    private static final String LORE = "item." + MerchantsMod.MOD_ID + ".pawn_ticket.";

    private static Item item() {
        var key = ResourceKey.create(Registries.ITEM, ID);
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key).stacksTo(1)));
    }

    static void register() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:op_blocks"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> output.accept(ITEM));
    }

    /** 开票：票面写着当了什么、几日为期、赎回要多少钱。 */
    static ItemStack write(PawnLedger.Pledge pledge, int days, Component cost) {
        var ticket = new ItemStack(ITEM);
        ticket.set(TYPE, new PawnTicket(pledge.id(), pledge.shop()));
        ticket.set(DataComponents.LORE, new ItemLore(List.of(
                line("goods", pledge.goods().getHoverName()), line("term", days), line("cost", cost))));
        return ticket;
    }

    private static Component line(String key, Object word) {
        return Component.translatable(LORE + key, word).withStyle(style -> style.withItalic(false).withColor(ChatFormatting.GRAY));
    }
}
