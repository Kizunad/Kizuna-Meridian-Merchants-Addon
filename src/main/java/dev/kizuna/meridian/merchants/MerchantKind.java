package dev.kizuna.meridian.merchants;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.brewing.fabric.BrewItemStacks;
import dev.kizuna.meridian.brewing.server.BrewKind;
import dev.kizuna.meridian.brewing.server.BrewQuality;
import dev.kizuna.meridian.brewing.server.BrewUse;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.story.server.MerchantStanding.Leaning;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.tags.TagKey;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 一类商人的数据登记（{@code data/<命名空间>/merchant/<名>.json}）：品性、坐在哪类聚落的哪间屋、卖什么、收什么。
 * 以后加商人只加一份登记，不改代码。
 *
 * <p>货单按物品标签走：做物品的窗口把物品写进对应的标签就上架，价钱档跟着标签走。
 * 炼药成品单列一种写法，造出来和自己熬的是同一份物品数据；带组件的特别物品（药方羊皮纸）用原版物品写法。
 *
 * @param id        登记名，也是台词键的一段
 * @param leaning   品性：正、中、邪
 * @param settlement 坐店的聚落种类（野外房屋的结构 ID）
 * @param house     坐在这座聚落的哪间屋（野外房屋登记的屋名）
 * @param daily     每个游戏日从货单里摆出几样
 * @param till      每个游戏日开张时钱匣补到多少文（收货就从这里付）
 * @param skin      掌柜穿哪张人物皮肤（剧情 {@code StorySkins} 里的人物 ID），每位掌柜各一张
 * @param calm      掌柜不打架时摆哪种平和站姿（PA-Mobs 公共平和待机池里的姿态名，如 {@code hands_behind}），每位掌柜各一种
 * @param wares     货单
 * @param buys      收什么
 * @param pawn      当铺的规矩；不是当铺的为空
 * @param smith     磨客人兵器的规矩；不磨的为空
 */
public record MerchantKind(Identifier id, Leaning leaning, Identifier settlement, String house, int daily, int till,
                           String skin, String calm, List<Ware> wares, List<Want> buys, Optional<Pawn> pawn,
                           Optional<SmithRules> smith) {
    /** 登记里没写 {@code post} 的不坐店，落在这个哪儿都没有的聚落名下。 */
    static final Identifier ROAD = Identifier.parse("meridian_merchants:road");
    /** 平和站姿名：PA-Mobs 按 {@code calm_<名>} 找剪辑，只用小写字母和下划线。 */
    private static final Pattern CALM_NAME = Pattern.compile("[a-z_]+");

    public MerchantKind {
        wares = List.copyOf(wares);
        buys = List.copyOf(buys);
        if (daily <= 0 || till < 0) {
            throw new IllegalArgumentException("商人 " + id + " 的每日样数或钱匣不对");
        }
        if (!StorySkins.known(skin)) {
            throw new IllegalArgumentException("商人 " + id + " 的皮肤剧情里没有: " + skin);
        }
        if (!CALM_NAME.matcher(calm).matches()) {
            throw new IllegalArgumentException("商人 " + id + " 的平和站姿名写错了: " + calm);
        }
    }

    /** 台词、名字的键前缀：{@code merchant.<命名空间>.<名>.}。 */
    public String key() {
        return "merchant." + id.getNamespace() + "." + id.getPath() + ".";
    }

    /**
     * 货单一项：一种货（或一个标签下的每种货），一份的底价（文）、每天摆几份、一份几件（短箭这类按包卖），
     * 这一项一天最多摆几样（标签很大时免得把别的货挤没；没写就不限）。
     */
    public record Ware(Source source, int price, int count, int pack, int pick) {
        static final int UNLIMITED = Integer.MAX_VALUE;

        /** 这一项摊开成的各种货，每种一份原样（件数为每天摆的总件数）。标签空着就没有。 */
        List<ItemStack> expand() {
            var stacks = new ArrayList<ItemStack>();
            for (var stack : source.stacks()) {
                stacks.add(stack.copyWithCount(Math.min(count * pack, stack.getMaxStackSize())));
            }
            return stacks;
        }
    }

    /** 收货一项：认哪些东西，每件底价几文。 */
    public record Want(TagKey<Item> tag, int price) {
        boolean wants(ItemStack stack) {
            return !stack.isEmpty() && stack.is(tag);
        }
    }

    /**
     * 当铺的规矩。
     *
     * @param days 当期几日，过了归铺子
     * @param interest 利钱，占当价的百分之几
     * @param takes 收当哪些东西、每件足色的底价；排在前头的先认
     */
    public record Pawn(int days, int interest, List<Want> takes) {
        public Pawn {
            takes = List.copyOf(takes);
            if (days <= 0 || interest < 0 || takes.isEmpty()) {
                throw new IllegalArgumentException("当铺的当期、利钱或收当的东西不对");
            }
        }

        Optional<Want> want(ItemStack stack) {
            return takes.stream().filter(take -> take.wants(stack)).findFirst();
        }
    }

    /** 货的来处：一个物品标签、一件写全组件的物品，或者一种炼药成品。 */
    public sealed interface Source permits Tagged, Exact, Brewed {
        List<ItemStack> stacks();
    }

    public record Tagged(TagKey<Item> tag) implements Source {
        @Override
        public List<ItemStack> stacks() {
            var stacks = new ArrayList<ItemStack>();
            BuiltInRegistries.ITEM.getTagOrEmpty(tag).forEach(holder -> stacks.add(new ItemStack(holder)));
            return stacks;
        }
    }

    public record Exact(ItemStack stack) implements Source {
        @Override
        public List<ItemStack> stacks() {
            return List.of(stack.copy());
        }
    }

    public record Brewed(BrewKind kind, BrewQuality quality, BrewUse use) implements Source {
        @Override
        public List<ItemStack> stacks() {
            return List.of(BrewItemStacks.create(kind, quality, use));
        }
    }

    // ---------- 读登记 ----------

    static MerchantKind parse(Identifier id, JsonObject json, HolderLookup.Provider registries) {
        var leaning = Leaning.of(GsonHelper.getAsString(json, "leaning"))
                .orElseThrow(() -> new IllegalArgumentException("商人 " + id + " 的品性写错了"));
        var settlement = ROAD;
        String house = "";
        if (json.has("post")) {
            var post = GsonHelper.getAsJsonObject(json, "post");
            settlement = Identifier.parse(GsonHelper.getAsString(post, "settlement"));
            house = GsonHelper.getAsString(post, "house");
        }
        int daily = GsonHelper.getAsInt(json, "daily");
        int till = GsonHelper.getAsInt(json, "till");
        var skin = GsonHelper.getAsString(json, "skin");
        var calm = GsonHelper.getAsString(json, "calm");
        var wares = new ArrayList<Ware>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, "wares")) {
            wares.add(ware(GsonHelper.convertToJsonObject(element, "ware"), registries));
        }
        Optional<Pawn> pawn = Optional.empty();
        if (json.has("pawn")) {
            var rules = GsonHelper.getAsJsonObject(json, "pawn");
            pawn = Optional.of(new Pawn(GsonHelper.getAsInt(rules, "days"), GsonHelper.getAsInt(rules, "interest"),
                    wants(rules, "takes")));
        }
        Optional<SmithRules> smith = Optional.empty();
        if (json.has("smith")) {
            var rules = GsonHelper.getAsJsonObject(json, "smith");
            smith = Optional.of(new SmithRules(GsonHelper.getAsInt(rules, "whet_price"),
                    GsonHelper.getAsInt(rules, "restore"), GsonHelper.getAsInt(rules, "whet_ticks"),
                    GsonHelper.getAsInt(rules, "reforge_price"), GsonHelper.getAsInt(rules, "reforge_ticks")));
        }
        return new MerchantKind(id, leaning, settlement, house, daily, till, skin, calm, wares, wants(json, "buys"), pawn,
                smith);
    }

    private static List<Want> wants(JsonObject json, String key) {
        var wants = new ArrayList<Want>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, key, new JsonArray())) {
            var want = GsonHelper.convertToJsonObject(element, key);
            wants.add(new Want(tag(GsonHelper.getAsString(want, "tag")), GsonHelper.getAsInt(want, "price")));
        }
        return wants;
    }

    private static Ware ware(JsonObject json, HolderLookup.Provider registries) {
        int price = GsonHelper.getAsInt(json, "price");
        int count = GsonHelper.getAsInt(json, "count", 1);
        int pack = GsonHelper.getAsInt(json, "pack", 1);
        int pick = GsonHelper.getAsInt(json, "pick", Ware.UNLIMITED);
        if (price <= 0 || count <= 0 || pack <= 0 || pick <= 0) {
            throw new IllegalArgumentException("货单的价钱、份数、每份件数和每天样数都要是正数：" + json);
        }
        Source source;
        if (json.has("tag")) {
            source = new Tagged(tag(GsonHelper.getAsString(json, "tag")));
        } else if (json.has("brew")) {
            var kind = Arrays.stream(BrewKind.values())
                    .filter(brew -> brew.path().equals(GsonHelper.getAsString(json, "brew")))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("没有这种药：" + json));
            var quality = BrewQuality.valueOf(GsonHelper.getAsString(json, "quality", "common")
                    .toUpperCase(Locale.ROOT));
            var use = BrewUse.valueOf(GsonHelper.getAsString(json, "use", "drink").toUpperCase(Locale.ROOT));
            source = new Brewed(kind, quality, use);
        } else {
            var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
            var stack = ItemStack.CODEC.parse(ops, GsonHelper.getAsJsonObject(json, "stack")).getOrThrow();
            source = new Exact(stack);
        }
        return new Ware(source, price, count, pack, pick);
    }

    private static TagKey<Item> tag(String id) {
        return TagKey.create(Registries.ITEM, Identifier.parse(id));
    }
}
