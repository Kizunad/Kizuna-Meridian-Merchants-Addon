package dev.kizuna.meridian.merchants;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches;
import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.wildhouses.api.WildHouse;
import dev.kizuna.meridian.wildhouses.api.WildSettlements;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * 坐店的商人：每座聚落里每类商人一位，身份由「聚落编号 + 商人类」算出，重进世界、区块重载都认同一个人。
 * 存档只记谁坐在哪、今天开过张没有；货在商人背囊里，今天摆哪几样由日子算（{@link ShopGoods}）。
 *
 * <p>玩家走进有商人登记的聚落时，商人站位所在的区块已在跑实体，人又不在，就请他入座（坐店的一直在店里，不用走来）。
 * 不每 tick 扫：每秒看一眼在线玩家脚下是哪座聚落。
 */
final class TownShops extends SavedData {
    static final String KEEPER = "meridian_merchants.keeper";
    static final String KIND_TAG = "meridian_merchants.kind=";
    static final long DAY = 24_000L;
    /** PA-Mobs 平和待机标签前缀（{@code MobIdlePoses.CALM_PREFIX}），后接姿态名：不打架时摆这一种，不摆拳架。 */
    static final String CALM_PREFIX = "kizuna_players_animation_mobs.calm.";
    /** PA-Mobs 玩家骨架标签（{@code MobIdlePoses.PLAYER_SKELETON_TAG}）：穿了剧情皮肤的流浪商人播玩家版剪辑，不播袍服版。 */
    static final String PLAYER_SKELETON = "kizuna_players_animation_mobs.skeleton.player";
    /** 入口往屋里走几格算柜台后头；站不住就在屋里找最近一格能站的。 */
    private static final int INSIDE = 2;
    private static final int SEARCH = 4;

    /**
     * 一位坐店商人：身份、哪类、哪座聚落、站哪、朝哪、哪天开过张（还没开过是最小值）。
     * 掌柜被打死以后（用户 12-18）：{@code generation} 换过几任（0 是原来那位），{@code vacantUntil} 这家店关到哪一刻，
     * {@code wary} 杀了同聚落掌柜的玩家 → 这里的掌柜对他冷淡到哪一刻。
     */
    record Shop(UUID merchant, Identifier kind, String settlement, BlockPos post, float facing, long stocked,
                int generation, long vacantUntil, Map<UUID, Long> wary) {
        static final Codec<Shop> CODEC = RecordCodecBuilder.create(b -> b.group(
                UUIDUtil.STRING_CODEC.fieldOf("merchant").forGetter(Shop::merchant),
                Identifier.CODEC.fieldOf("kind").forGetter(Shop::kind),
                Codec.STRING.fieldOf("settlement").forGetter(Shop::settlement),
                BlockPos.CODEC.fieldOf("post").forGetter(Shop::post),
                Codec.FLOAT.fieldOf("facing").forGetter(Shop::facing),
                Codec.LONG.fieldOf("stocked").forGetter(Shop::stocked),
                Codec.INT.optionalFieldOf("generation", 0).forGetter(Shop::generation),
                Codec.LONG.optionalFieldOf("vacant_until", Long.MIN_VALUE).forGetter(Shop::vacantUntil),
                Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.LONG).optionalFieldOf("wary", Map.of())
                        .forGetter(Shop::wary)
        ).apply(b, Shop::new));

        Shop(UUID merchant, Identifier kind, String settlement, BlockPos post, float facing, long stocked) {
            this(merchant, kind, settlement, post, facing, stocked, 0, Long.MIN_VALUE, Map.of());
        }

        Shop stocked(long day) {
            return new Shop(merchant, kind, settlement, post, facing, day, generation, vacantUntil, wary);
        }
    }

    static final SavedDataType<TownShops> TYPE = new SavedDataType<>(
            Identifier.parse("meridian_merchants:town_shops_v1"), () -> new TownShops(List.of()),
            Shop.CODEC.listOf().xmap(TownShops::new, data -> List.copyOf(data.shops.values())), null);
    private final Map<UUID, Shop> shops = new HashMap<>();

    private TownShops(List<Shop> saved) {
        saved.forEach(shop -> shops.put(shop.merchant(), shop));
    }

    static TownShops get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    static long day(ServerLevel level) {
        return Math.floorDiv(level.getOverworldClockTime(), DAY);
    }

    static UUID merchantId(String settlement, Identifier kind) {
        return merchantId(settlement, kind, 0);
    }

    /** 第几任掌柜的身份：0 是原来那位（和老档一致），之后每换一任一个新身份。 */
    static UUID merchantId(String settlement, Identifier kind, int generation) {
        String name = "meridian_merchants:keeper/" + settlement + "/" + kind;
        if (generation > 0) {
            name += "/" + generation;
        }
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    /** 这座聚落这类店的记录（不论现在是第几任）。 */
    private Optional<Shop> slot(String settlement, Identifier kind) {
        return shops.values().stream().filter(shop -> shop.settlement().equals(settlement) && shop.kind().equals(kind))
                .findFirst();
    }

    // ---------- 掌柜被打死（用户 12-18） ----------

    /** 掌柜死了以后店关几天、换新人。 */
    static final long VACANT = 3 * DAY;
    /** 同聚落别的掌柜对凶手冷淡几天。 */
    static final long WARY = 3 * DAY;
    /** 接替的新掌柜（还没有自己的皮肤：群演池里挑一张脸）。 */
    static final String SUCCESSOR = "meridian_merchants.successor";

    /**
     * 掌柜死了：这家店当天关门，{@link #VACANT} 后换一位新掌柜（新身份、新名字、新脸，对玩家的口碑重新算）；
     * 是玩家杀的，同聚落别的掌柜对他冷淡 {@link #WARY}。返回这是不是登记过的掌柜。
     */
    boolean slain(ServerLevel level, Mob keeper, Optional<UUID> killer) {
        var shop = shops.get(keeper.getUUID());
        if (shop == null) {
            return false;
        }
        long now = level.getOverworldClockTime();
        shops.put(shop.merchant(), new Shop(shop.merchant(), shop.kind(), shop.settlement(), shop.post(), shop.facing(),
                Long.MIN_VALUE, shop.generation() + 1, now + VACANT, shop.wary()));
        PawnLedger.get(level).extend(PawnLedger.shop(shop.settlement(), shop.kind()), VACANT, now);
        killer.ifPresent(player -> {
            for (var other : List.copyOf(shops.values())) {
                if (other.settlement().equals(shop.settlement())) {
                    var wary = new HashMap<>(other.wary());
                    wary.put(player, now + WARY);
                    shops.put(other.merchant(), new Shop(other.merchant(), other.kind(), other.settlement(),
                            other.post(), other.facing(), other.stocked(), other.generation(), other.vacantUntil(),
                            Map.copyOf(wary)));
                }
            }
        });
        setDirty();
        return true;
    }

    /** 这位掌柜此刻是不是对这名玩家冷淡（他杀了同聚落的掌柜，还没过 {@link #WARY}）。 */
    boolean wary(ServerLevel level, Mob keeper, UUID player) {
        var shop = shops.get(keeper.getUUID());
        return shop != null && shop.wary().getOrDefault(player, Long.MIN_VALUE) > level.getOverworldClockTime();
    }

    /** 这位掌柜接的是谁的班；原来那位、不坐店的为空。 */
    Optional<UUID> predecessor(UUID merchant) {
        return shop(merchant).filter(shop -> shop.generation() > 0)
                .map(shop -> merchantId(shop.settlement(), shop.kind(), shop.generation() - 1));
    }

    Optional<Shop> shop(UUID merchant) {
        return Optional.ofNullable(shops.get(merchant));
    }

    /** 这个人是不是坐店商人，是哪一类。认实体标签，重载以后也认得。 */
    static Optional<MerchantKind> kind(Mob mob) {
        if (!mob.entityTags().contains(KEEPER) && !RoadStalls.is(mob)) {
            return Optional.empty();
        }
        return mob.entityTags().stream().filter(tag -> tag.startsWith(KIND_TAG)).findFirst()
                .flatMap(tag -> MerchantKinds.get(Identifier.parse(tag.substring(KIND_TAG.length()))));
    }

    // ---------- 入座 ----------

    /** 掌柜挨打的反应配置键。 */
    static final String REACTION = "meridian_merchants:keeper";
    /** 掌柜吓跑以后隔多久回店（一日）。 */
    static final int BACK = 24000;

    /** 每秒一次：这位玩家站在哪座聚落里，就把那里登记的商人请到位。 */
    void patrol(ServerLevel level, ServerPlayer player) {
        var settlement = WildSettlements.containing(level, player.blockPosition());
        if (settlement.isEmpty()) {
            return;
        }
        for (var kind : MerchantKinds.at(settlement.get().kind())) {
            settlement.get().house(kind.house())
                    .ifPresent(house -> seat(level, player, settlement.get().id(), house, kind));
        }
    }

    /** 请这类商人坐进这间屋；已经在了就是他。站位所在区块还没跑实体时不动，等下一次。 */
    Optional<Mob> seat(ServerLevel level, String settlement, WildHouse house, MerchantKind kind) {
        return seat(level, null, settlement, house, kind);
    }

    /** 同上，由走进聚落的这名玩家引来：柜台有人看得见时，掌柜从看不见的地方走进店（{@link #seat(ServerLevel, ServerPlayer, String, BlockPos, float, MerchantKind)}）。 */
    Optional<Mob> seat(ServerLevel level, ServerPlayer player, String settlement, WildHouse house, MerchantKind kind) {
        var known = slot(settlement, kind.id()).orElse(null);
        var post = known != null ? Optional.of(known.post()) : post(level, house);
        if (post.isEmpty()) {
            return Optional.empty();
        }
        return seat(level, player, settlement, post.get(), house.facing().toYRot(), kind);
    }

    /**
     * 每位掌柜一身自己的皮肤（客户端换剧情的人形渲染，不用原版流浪商人那副身子），不打架时摆自己那种平和站姿，
     * 不摆拳架。站姿走 PA-Mobs 的公共平和待机池，闲时专属剪辑到了再另接。
     */
    static void dress(Mob keeper, MerchantKind kind) {
        if (keeper.entityTags().contains(SmithBench.AT_WORK)) {
            // 正在砧前给客人干活，站姿归那边管。
            return;
        }
        if (keeper.entityTags().contains(SUCCESSOR)) {
            // 接替的新掌柜：一家一张自己的脸，不穿原掌柜那张（用户 12-18：换人换新面孔）。
            // 旧档里已经穿着群演脸的不换，免得同一个人忽然换了长相；没有自己那张的店也从群演里挑。
            // 三家店的话里都是「他」，只从男子的脸里挑。
            var own = Successors.skin(kind);
            if (own.isPresent() && !keeper.hasAttached(StorySkins.SKIN)) {
                StorySkins.dress(keeper, own.get());
            } else {
                StorySkins.dressPasserby(keeper, "男", null);
            }
        } else {
            StorySkins.dress(keeper, kind.skin());
        }
        keeper.addTag(PLAYER_SKELETON);
        keeper.entityTags().stream().filter(tag -> tag.startsWith(CALM_PREFIX) && !tag.equals(CALM_PREFIX + kind.calm()))
                .toList().forEach(keeper::removeTag);
        keeper.addTag(CALM_PREFIX + kind.calm());
    }

    /** 请一位商人坐到指定站位上（测试也走这里）。人已在场就直接认他。 */
    Optional<Mob> seat(ServerLevel level, String settlement, BlockPos post, float facing, MerchantKind kind) {
        return seat(level, null, settlement, post, facing, kind);
    }

    /**
     * 同上。坐店的本来就在店里：柜台那一格此刻没人看得见（屋里没人、隔着墙）就当场坐好；
     * 有人看得见（玩家已站在店里、看着柜台）不许当面冒出来（用户 12-15、orch 12-16）——
     * 从看不见的远处生成、走进店到柜台后头（{@link HumanoidVisitors#enter}，走到前不做买卖；一直找不到看不见的地方走来时
     * 照它的上限直接站到位）。游戏里都由走进聚落的玩家引来（{@link #patrol}）；没有玩家的（测试直接摆一位）直接坐好。
     */
    Optional<Mob> seat(ServerLevel level, ServerPlayer player, String settlement, BlockPos post, float facing,
                       MerchantKind kind) {
        var known = slot(settlement, kind.id());
        if (known.isPresent() && known.get().vacantUntil() > level.getOverworldClockTime()) {
            // 掌柜被打死了：店关着，过几天才来新人（用户 12-18）。
            return Optional.empty();
        }
        int generation = known.map(Shop::generation).orElse(0);
        var id = merchantId(settlement, kind.id(), generation);
        if (level.getEntity(id) instanceof Mob present && present.entityTags().contains(KEEPER)) {
            if (HumanoidVisitors.withdrawing(present)) {
                // 走不到柜台、转成撤走的那一位：由他走远消失，之后再请新的一位。
                return Optional.empty();
            }
            // 旧存档里先坐下的掌柜也穿上、也换站姿、也补上挨打的反应；已穿着同一张、已有同一种就不动。
            dress(present, kind);
            if (HumanoidReactions.profileOf(present).isEmpty()) {
                HumanoidReactions.assign(present, REACTION, settlement, post);
            }
            if (HumanoidApproaches.phase(id).filter(phase -> phase == HumanoidApproaches.Phase.ARRIVED).isPresent()) {
                // 刚走到柜台后头：接过来，转向店门那一面站好。
                HumanoidApproaches.release(id);
                face(present, facing);
            }
            return Optional.of(present);
        }
        if (!level.isPositionEntityTicking(post)) {
            return Optional.empty();
        }
        var form = new HumanoidVisitors.Guest<>(EntityTypes.WANDERING_TRADER, HumanoidTier.MORTAL);
        // 换过人的店：新掌柜新名字（待 Gemini）。
        var name = Component.translatable(kind.key() + (generation == 0 ? "name" : "successor.name"));
        Optional<WanderingTrader> guest;
        if (player != null && player.level() == level) {
            guest = HumanoidVisitors.enter(player, id, name, form, post);
        } else {
            guest = HumanoidVisitors.arrive(level, post, id, name, form);
        }
        if (guest.isEmpty()) {
            return Optional.empty();
        }
        var keeper = guest.get();
        keeper.addTag(KEEPER);
        keeper.addTag(KIND_TAG + kind.id());
        keeper.addTag("meridian.no_taunt");
        if (generation > 0) {
            keeper.addTag(SUCCESSOR);
        }
        dress(keeper, kind);
        HumanoidReactions.assign(keeper, REACTION, settlement, post);
        if (HumanoidVisitors.ready(keeper)) {
            face(keeper, facing);
        }
        // 头一回入座，或者原来那位没了、换新人坐店：背囊是空的，当天重新开张。
        known.filter(shop -> !shop.merchant().equals(id)).ifPresent(shop -> shops.remove(shop.merchant()));
        var wary = known.map(Shop::wary).orElse(Map.of());
        shops.put(id, new Shop(id, kind.id(), settlement, post, facing, Long.MIN_VALUE, generation, Long.MIN_VALUE,
                wary));
        setDirty();
        open(level, keeper, kind);
        return Optional.of(keeper);
    }

    private static void face(Mob keeper, float facing) {
        keeper.setYRot(facing);
        keeper.setYHeadRot(facing);
        keeper.setYBodyRot(facing);
    }

    /** 今天还没开张就开张：摆货、补钱匣。玩家搭话、商人入座时都会问一次。 */
    void open(ServerLevel level, Mob keeper, MerchantKind kind) {
        var shop = shops.get(keeper.getUUID());
        long today = day(level);
        if (shop == null || shop.stocked() >= today) {
            return;
        }
        ShopGoods.restock(keeper, kind, today);
        shops.put(shop.merchant(), shop.stocked(today));
        setDirty();
    }

    /** 模板里标掌柜站位的锚点名（数据结构方块写 counter，放在柜台后头掌柜站的那一格）。 */
    static final String COUNTER = "counter";

    /**
     * 柜台后头那一格：模板标了 {@link #COUNTER} 锚点的（镇里的铺子）就从锚点找起，没标的（饮马驿站）从入口往屋里走两格找起；
     * 站不住就在屋里按远近找一格脚下实、身上空的。
     */
    static Optional<BlockPos> post(ServerLevel level, WildHouse house) {
        var inward = house.facing().getOpposite();
        var start = house.anchor(COUNTER).orElse(house.entrance().relative(inward, INSIDE));
        if (!level.isLoaded(start)) {
            return Optional.empty();
        }
        BlockPos best = null;
        for (var pos : BlockPos.withinManhattan(start, SEARCH, 1, SEARCH)) {
            if (house.contains(pos) && standable(level, pos)) {
                best = pos.immutable();
                break;
            }
        }
        return Optional.ofNullable(best);
    }

    static boolean standable(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos.below()).isSolid()
                && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                && level.getFluidState(pos).isEmpty();
    }
}
