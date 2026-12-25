package dev.kizuna.meridian.merchants.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 铁匠肯接的一样定打：{@code data/<命名空间>/smith_order/<名>.json}。料由客人自己带，下定时一并交。
 *
 * @param id 登记名
 * @param smiths 哪几位铁匠接（商人登记名）
 * @param result 打出来的东西
 * @param materials 用什么料、各几件
 * @param wage 工钱底价（文），照声望加减
 * @param deposit 定钱占工钱的百分之几，余下的取货时付
 * @param days 几日后能取
 */
public record SmithOrder(Identifier id, List<Identifier> smiths, ItemStack result, List<Material> materials, int wage,
                         int deposit, int days) {
    private static final int PERCENT = 100;
    private static final int DEFAULT_DEPOSIT = 50;

    /** 一样料。 */
    public record Material(Item item, int count) {
        private static final Codec<Material> CODEC = RecordCodecBuilder.create(b -> b.group(
                BuiltInRegistries.ITEM.byNameCodec().fieldOf("item").forGetter(Material::item),
                Codec.intRange(1, Integer.MAX_VALUE).fieldOf("count").forGetter(Material::count))
                .apply(b, Material::new));
    }

    /** 定钱和尾款，合起来正好是工钱。 */
    public record Bill(long deposit, long balance) { }

    public SmithOrder {
        smiths = List.copyOf(smiths);
        materials = List.copyOf(materials);
        if (smiths.isEmpty() || result.isEmpty() || materials.isEmpty() || wage < 2 || days <= 0 || deposit <= 0
                || deposit >= PERCENT) {
            throw new IllegalArgumentException("定打 " + id + " 的铁匠、成品、用料、工钱、定钱或工期不对");
        }
        if (materials.stream().map(Material::item).collect(Collectors.toSet()).size()
                != materials.size()) {
            throw new IllegalArgumentException("定打 " + id + " 同一样料写了两遍");
        }
    }

    public static Codec<SmithOrder> codec(Identifier id) {
        return RecordCodecBuilder.create(b -> b.group(
                Identifier.CODEC.listOf().fieldOf("smiths").forGetter(SmithOrder::smiths),
                ItemStack.CODEC.fieldOf("result").forGetter(SmithOrder::result),
                Material.CODEC.listOf().fieldOf("materials").forGetter(SmithOrder::materials),
                Codec.INT.fieldOf("wage").forGetter(SmithOrder::wage),
                Codec.INT.optionalFieldOf("deposit", DEFAULT_DEPOSIT).forGetter(SmithOrder::deposit),
                Codec.INT.fieldOf("days").forGetter(SmithOrder::days))
                .apply(b, (smiths, result, materials, wage, deposit, days) ->
                        new SmithOrder(id, smiths, result, materials, wage, deposit, days)));
    }

    /** 工钱（已照声望加减）怎么分两回付；定钱零头往上收。 */
    public Bill bill(long price) {
        long first = Math.ceilDiv(price * deposit, PERCENT);
        return new Bill(first, price - first);
    }
}
