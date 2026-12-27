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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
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
 * @param shares    货架上几档货合起来最少、最多摆几样；空着就整张货单混着抽
 * @param buys      收什么，排在前头的先认
 * @param pawn      当铺的规矩；不是当铺的为空
 * @param smith     磨客人兵器的规矩；不磨的为空
 * @param remarks   客人点到哪种货说哪组话，排在前头的先认；空着就不说
 * @param secondhand 收磨损过的东西的规矩；为空就不看磨损，一律整价
 * @param patter    讲价时用哪一类铺子的话
 * @param dear      一件的收价到几文算贵货：贵货柜上付不出时指条路（{@code beyond}）；为空就照 {@link Secondhand} 的说法
 */
public record MerchantKind(Identifier id, Leaning leaning, Identifier settlement, String house, int daily, int till,
                           String skin, String calm, List<Ware> wares, List<Share> shares, List<Want> buys,
                           Optional<Pawn> pawn,
                           Optional<SmithRules> smith, List<Remark> remarks, Optional<Secondhand> secondhand,
                           Patter patter, Optional<Integer> dear) {
    /** 登记里没写 {@code post} 的不坐店，落在这个哪儿都没有的聚落名下。 */
    static final Identifier ROAD = Identifier.parse("meridian_merchants:road");
    /** 平和站姿名：PA-Mobs 按 {@code calm_<名>} 找剪辑，只用小写字母和下划线。 */
    private static final Pattern CALM_NAME = Pattern.compile("[a-z_]+");
    private static final int WHOLE = 100;

    public MerchantKind {
        wares = List.copyOf(wares);
        shares = List.copyOf(shares);
        buys = List.copyOf(buys);
        remarks = List.copyOf(remarks);
        if (daily <= 0 || till < 0) {
            throw new IllegalArgumentException("商人 " + id + " 的每日样数或钱匣不对");
        }
        if (dear.filter(price -> price <= 0).isPresent()) {
            throw new IllegalArgumentException("商人 " + id + " 的贵货价钱要大于零：" + dear.get());
        }
        if (!StorySkins.known(skin)) {
            throw new IllegalArgumentException("商人 " + id + " 的皮肤剧情里没有: " + skin);
        }
        if (!CALM_NAME.matcher(calm).matches()) {
            throw new IllegalArgumentException("商人 " + id + " 的平和站姿名写错了: " + calm);
        }
        for (var share : shares) {
            if (share.min() > daily) {
                throw new IllegalArgumentException("商人 " + id + " 的份额比每日样数还多: " + share);
            }
            for (var tier : share.tiers()) {
                if (wares.stream().noneMatch(ware -> ware.tier().equals(tier))) {
                    throw new IllegalArgumentException("商人 " + id + " 的货单里没有这一档: " + tier);
                }
            }
        }
    }

    /** 台词、名字的键前缀：{@code merchant.<命名空间>.<名>.}。 */
    public String key() {
        return "merchant." + id.getNamespace() + "." + id.getPath() + ".";
    }

    /**
     * 货单一项：一种货（或一个标签下的每种货），一份的底价（文）、每天摆几份、一份几件（短箭这类按包卖），
     * 这一项一天最多摆几样（标签很大时免得把别的货挤没；没写就不限），
     * 算哪一档（给 {@link Share} 认；不分档的为空串）。
     */
    public record Ware(Source source, int price, int count, int pack, int pick, String tier) {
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

    /** 货架的一份份额：这几档合起来一天最少、最多摆几样。货不够时空出来的位子让给别的档。 */
    public record Share(Set<String> tiers, int min, int max) {
        public Share {
            tiers = Set.copyOf(tiers);
            if (tiers.isEmpty() || min < 0 || max < min) {
                throw new IllegalArgumentException("货架份额的档名或最少、最多写错了");
            }
        }

        boolean covers(String tier) {
            return tiers.contains(tier);
        }
    }

    /**
     * 收货一项：认哪些东西，每件底价几文，同一样东西一天最多收几件。
     * 一天零件就是不收：东西照样列在卖货那页，点了听他说一句 {@code refuse}；限了件数的收够了说 {@code enough}。
     */
    public record Want(TagKey<Item> tag, int price, int daily) {
        static final int UNLIMITED = Integer.MAX_VALUE;

        public Want {
            if (price <= 0 || daily < 0) {
                throw new IllegalArgumentException("收货的底价或每天件数写错了：" + tag.location());
            }
        }

        Want(TagKey<Item> tag, int price) {
            this(tag, price, UNLIMITED);
        }

        boolean wants(ItemStack stack) {
            return !stack.isEmpty() && stack.is(tag);
        }

        boolean refused() {
            return daily == 0;
        }
    }

    /** 讲价的话按铺子分三类：卖货的铺子、吃喝的摊和店、住店。键在 {@code haggle.<类>.}、{@code mood.<类>.} 下。 */
    public enum Patter {
        GOODS("goods"), FARE("fare"), LODGING("lodging");

        final String key;

        Patter(String key) {
            this.key = key;
        }

        static Patter of(String key) {
            return Arrays.stream(values()).filter(patter -> patter.key.equals(key)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("没有这类讲价的话：" + key));
        }
    }

    /** 这样东西归收货单的哪一项；不收也不提的为空。 */
    Optional<Want> want(ItemStack goods) {
        return buys.stream().filter(want -> want.wants(goods)).findFirst();
    }

    /** 一组说货的话：认哪些货、用哪组台词（键 {@code remark.<组名>.1} 起，每组 {@link #LINES} 句）。 */
    public record Remark(TagKey<Item> tag, String group) {
        static final int LINES = 3;
        /** 哪组都没对上时用的话：不提材质和工艺。 */
        static final String PLAIN = "plain";
    }

    /** 收这一件的底价：讲究磨损的先折价，还没算声望。 */
    long worth(Want want, ItemStack goods) {
        return secondhand.map(rules -> rules.worth(want.price(), goods)).orElse((long) want.price());
    }

    /**
     * 这一件柜上付不出时要不要指他去别处。登记了贵货价钱的，够贵就指；没登记的铁匠只在开张的钱匣都付不起时指。
     *
     * @param bid 按声望算好的实价
     */
    boolean sendsOn(Want want, ItemStack goods, long bid) {
        return dear.map(price -> worth(want, goods) >= price).orElse(secondhand.isPresent() && bid > till);
    }

    /** 说这件货用哪组台词；这位掌柜没备话就为空。 */
    Optional<String> remark(ItemStack goods) {
        return remarks.isEmpty() ? Optional.empty() : Optional.of(group(remarks, goods));
    }

    private static String group(List<Remark> groups, ItemStack goods) {
        return groups.stream().filter(entry -> goods.is(entry.tag())).map(Remark::group).findFirst().orElse(Remark.PLAIN);
    }

    /**
     * 收磨损过的东西的规矩：按剩下的耐久折价。写了这一项的掌柜还要备两样话：磨损过半的那件为什么是这个价
     * （{@code worn.<组名>}，每组一句），整件比开张时的钱匣还贵时指条路（{@code beyond}）。
     *
     * @param floor  再破也按整价的百分之几算
     * @param groups 哪种东西用哪组话，排在前头的先认；都没对上用 {@link Remark#PLAIN}
     */
    public record Secondhand(int floor, List<Remark> groups) {
        private static final int HALF = 2;

        public Secondhand {
            groups = List.copyOf(groups);
            if (floor <= 0 || floor > WHOLE) {
                throw new IllegalArgumentException("收旧货的最低成数要在 1 到 100 之间：" + floor);
            }
        }

        /** 整价折成眼前这件的价，零头抹掉，至少一文；没有耐久的东西不折。 */
        long worth(long price, ItemStack goods) {
            if (!goods.isDamageableItem()) {
                return price;
            }
            long most = goods.getMaxDamage();
            long left = price * (most - goods.getDamageValue()) / most;
            return Math.max(1, Math.max(left, price * floor / WHOLE));
        }

        /** 磨损过半的用哪组话；没过半不用说。 */
        Optional<String> worn(ItemStack goods) {
            return goods.isDamageableItem() && goods.getDamageValue() * HALF > goods.getMaxDamage()
                    ? Optional.of(group(groups, goods)) : Optional.empty();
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

    /** 货的来处：一个物品标签、一件写全组件的物品、一种炼药成品，或者几张丹方。 */
    public sealed interface Source permits Tagged, Exact, Brewed, Formulas {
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

    /** 几张丹方，每张一样货；配 {@code pick} 一天只摆其中几张。 */
    public record Formulas(List<ItemStack> scrolls) implements Source {
        public Formulas {
            scrolls = List.copyOf(scrolls);
        }

        @Override
        public List<ItemStack> stacks() {
            return scrolls.stream().map(ItemStack::copy).toList();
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
        var shares = new ArrayList<Share>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, "shares", new JsonArray())) {
            var share = GsonHelper.convertToJsonObject(element, "share");
            var tiers = new HashSet<String>();
            GsonHelper.getAsJsonArray(share, "tiers").forEach(tier -> tiers.add(tier.getAsString()));
            shares.add(new Share(tiers, GsonHelper.getAsInt(share, "min", 0),
                    GsonHelper.getAsInt(share, "max", Ware.UNLIMITED)));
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
        Optional<Secondhand> secondhand = Optional.empty();
        if (json.has("secondhand")) {
            var rules = GsonHelper.getAsJsonObject(json, "secondhand");
            secondhand = Optional.of(new Secondhand(GsonHelper.getAsInt(rules, "floor"), groups(rules, "worn")));
        }
        return new MerchantKind(id, leaning, settlement, house, daily, till, skin, calm, wares, shares,
                buys(id, json, wares), pawn, smith, groups(json, "remarks"), secondhand,
                Patter.of(GsonHelper.getAsString(json, "patter", Patter.GOODS.key)),
                json.has("dear") ? Optional.of(GsonHelper.getAsInt(json, "dear")) : Optional.empty());
    }

    private static List<Remark> groups(JsonObject json, String key) {
        var groups = new ArrayList<Remark>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, key, new JsonArray())) {
            var entry = GsonHelper.convertToJsonObject(element, key);
            groups.add(new Remark(tag(GsonHelper.getAsString(entry, "tag")), GsonHelper.getAsString(entry, "group")));
        }
        return groups;
    }

    /**
     * 收货单。写 {@code tiers}、{@code percent} 的一条，收这几档自家卖的货，按卖价的百分之几给钱（零头抹掉）；
     * 一样东西挂在两档上的，按便宜的那档收。
     * 写 {@code refuse} 的一条是明说不收的标签。别的条目照物品标签和写死的价收。
     */
    private static List<Want> buys(Identifier id, JsonObject json, List<Ware> wares) {
        var buys = new ArrayList<Want>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, "buys", new JsonArray())) {
            var entry = GsonHelper.convertToJsonObject(element, "buys");
            if (entry.has("refuse")) {
                buys.add(new Want(tag(GsonHelper.getAsString(entry, "refuse")), 1, 0));
                continue;
            }
            if (!entry.has("tiers")) {
                buys.add(want(entry));
                continue;
            }
            int percent = GsonHelper.getAsInt(entry, "percent");
            if (percent <= 0 || percent >= WHOLE) {
                throw new IllegalArgumentException("商人 " + id + " 收自家货的成数要在 1 到 99 之间：" + percent);
            }
            var back = new ArrayList<Want>();
            for (var tier : GsonHelper.getAsJsonArray(entry, "tiers")) {
                var sold = wares.stream().filter(ware -> ware.tier().equals(tier.getAsString())).toList();
                if (sold.isEmpty()) {
                    throw new IllegalArgumentException("商人 " + id + " 的货单里没有这一档: " + tier.getAsString());
                }
                for (var ware : sold) {
                    if (!(ware.source() instanceof Tagged tagged)) {
                        throw new IllegalArgumentException("商人 " + id + " 只能按标签收回自家货: " + tier.getAsString());
                    }
                    back.add(new Want(tagged.tag(), ware.price() * percent / (WHOLE * ware.pack())));
                }
            }
            back.sort(Comparator.comparingInt(Want::price));
            buys.addAll(back);
        }
        return buys;
    }

    private static List<Want> wants(JsonObject json, String key) {
        var wants = new ArrayList<Want>();
        for (JsonElement element : GsonHelper.getAsJsonArray(json, key, new JsonArray())) {
            wants.add(want(GsonHelper.convertToJsonObject(element, key)));
        }
        return wants;
    }

    private static Want want(JsonObject json) {
        return new Want(tag(GsonHelper.getAsString(json, "tag")), GsonHelper.getAsInt(json, "price"),
                GsonHelper.getAsInt(json, "daily", Want.UNLIMITED));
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
        } else if (json.has("pill_formulas")) {
            var scrolls = new ArrayList<ItemStack>();
            for (JsonElement recipe : GsonHelper.getAsJsonArray(json, "pill_formulas")) {
                scrolls.add(formula(recipe.getAsString(), registries));
            }
            source = new Formulas(scrolls);
        } else {
            var ops = RegistryOps.create(JsonOps.INSTANCE, registries);
            var stack = ItemStack.CODEC.parse(ops, GsonHelper.getAsJsonObject(json, "stack")).getOrThrow();
            source = new Exact(stack);
        }
        return new Ware(source, price, count, pack, pick, GsonHelper.getAsString(json, "tier", ""));
    }

    private static ItemStack formula(String recipe, HolderLookup.Provider registries) {
        // 和遗迹箱子里的同一份物品数据：丹方纸加一个记丹方的组件。
        var components = new JsonObject();
        components.addProperty("meridian_brewing:pill_recipe", recipe);
        var scroll = new JsonObject();
        scroll.addProperty("id", "meridian_brewing:pill_scroll");
        scroll.add("components", components);
        return ItemStack.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, registries), scroll).getOrThrow();
    }

    private static TagKey<Item> tag(String id) {
        return TagKey.create(Registries.ITEM, Identifier.parse(id));
    }
}
