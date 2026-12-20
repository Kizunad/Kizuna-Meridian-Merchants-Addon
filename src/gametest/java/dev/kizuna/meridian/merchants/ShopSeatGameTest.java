package dev.kizuna.meridian.merchants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.story.fabric.StorySkins;
import dev.kizuna.meridian.story.server.MerchantStanding;
import dev.kizuna.meridian.story.server.MerchantStanding.Reputation;
import dev.kizuna.meridian.story.server.MerchantStanding.Tone;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import dev.kizuna.meridian.wildhouses.api.WildHouse;
import dev.kizuna.meridian.wildhouses.api.WildSettlements;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * 掌柜在屋里柜台后头入座、穿上登记的皮肤、打上自己那种平和站姿（不摆拳架）；正式登记的三类掌柜都坐饮马驿站、
 * 皮肤和站姿各不相同，每档会说的话中英都有。
 */
public final class ShopSeatGameTest {
    private static final List<String> SHIPPED = List.of("apothecary", "weaponsmith", "bookseller");
    private static final List<Integer> BANDS = List.of(80, 30, 0, -40, -90);

    @GameTest(maxTicks = 100)
    public void keeperSitsTwoStepsInsideTheDoorFacingOut(GameTestHelper test) {
        var level = test.getLevel();
        var door = test.absolutePos(new BlockPos(2, 1, 0));
        var floor = BoundingBox.fromCorners(test.absolutePos(new BlockPos(0, 0, 0)), test.absolutePos(new BlockPos(4, 3, 4)));
        for (var pos : BlockPos.betweenClosed(floor.minX(), floor.minY(), floor.minZ(), floor.maxX(), floor.minY(), floor.maxZ())) {
            level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
        }
        var house = new WildHouse("counter", floor, door, Direction.NORTH, true /* door */);
        var post = TownShops.post(level, house).orElseThrow();
        test.assertTrue(post.equals(door.south(2)), "站位不在门里两格：" + post + "，门在 " + door);
        var kind = MerchantKinds.get(ShopFixture.NEUTRAL).orElseThrow();
        var keeper = TownShops.get(level).seat(level, "gametest@seat/" + door.asLong(), house, kind).orElseThrow();
        test.assertTrue(keeper.blockPosition().equals(post), "掌柜没坐到站位上");
        test.assertTrue(Math.abs(keeper.getYRot() - Direction.NORTH.toYRot()) < 1, "掌柜没朝门外");
        test.assertTrue(TownShops.kind(keeper).map(MerchantKind::id).equals(java.util.Optional.of(kind.id())),
                "实体标签认不出是哪类掌柜");
        test.assertTrue(kind.skin().equals(keeper.getAttached(StorySkins.SKIN)),
                "掌柜没穿登记的皮肤：" + keeper.getAttached(StorySkins.SKIN));
        test.assertTrue(keeper.entityTags().contains(TownShops.CALM_PREFIX + kind.calm()),
                "掌柜没打登记的平和站姿：" + keeper.entityTags());
        test.assertTrue(keeper.entityTags().stream().filter(tag -> tag.startsWith(TownShops.CALM_PREFIX)).count() == 1,
                "掌柜打了不止一种平和站姿：" + keeper.entityTags());
        test.assertTrue(keeper.entityTags().contains(TownShops.PLAYER_SKELETON), "穿了皮肤的掌柜没打玩家骨架标签");
        // 同一人再请一次：认已在场的那位，不另生一个。
        var again = TownShops.get(level).seat(level, "gametest@seat/" + door.asLong(), house, kind).orElseThrow();
        test.assertTrue(again == keeper, "同一位掌柜又生了一个");
        keeper.discard();
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void keeperStandsOnTheCounterAnchorWhenTheTemplateMarksOne(GameTestHelper test) {
        var level = test.getLevel();
        var door = test.absolutePos(new BlockPos(2, 1, 0));
        var floor = BoundingBox.fromCorners(test.absolutePos(new BlockPos(0, 0, 0)), test.absolutePos(new BlockPos(4, 3, 4)));
        for (var pos : BlockPos.betweenClosed(floor.minX(), floor.minY(), floor.minZ(), floor.maxX(), floor.minY(), floor.maxZ())) {
            level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
        }
        // 镇里的铺子：柜台在屋子最里头，模板用数据结构方块标了掌柜站的那一格。
        var counter = test.absolutePos(new BlockPos(1, 1, 4));
        var house = new WildHouse("shop", floor, door, Direction.NORTH, true /* door */,
                List.of(new WildHouse.Anchor(TownShops.COUNTER, counter)));
        var post = TownShops.post(level, house).orElseThrow();
        test.assertTrue(post.equals(counter), "掌柜没站到模板标的柜台锚点：" + post + "，锚点在 " + counter);
        // 锚点那格被堵上了就在屋里就近找一格，不站进墙里。
        level.setBlockAndUpdate(counter, Blocks.OAK_PLANKS.defaultBlockState());
        var moved = TownShops.post(level, house).orElseThrow();
        test.assertTrue(!moved.equals(counter) && house.contains(moved) && moved.distManhattan(counter) <= 2,
                "锚点被堵时应当就近换一格：" + moved);
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void shippedKeepersSitInTheYinmaPostWithLinesForEveryTone(GameTestHelper test) {
        var zh = lang("zh_cn");
        var en = lang("en_us");
        var skins = new java.util.HashSet<String>();
        var calms = new java.util.HashSet<String>();
        for (var name : SHIPPED) {
            var kind = MerchantKinds.get(net.minecraft.resources.Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, name))
                    .orElseThrow(() -> new IllegalStateException("没登记 " + name));
            test.assertTrue(kind.settlement().equals(WildSettlements.YINMA_POST), name + " 不坐饮马驿站");
            test.assertTrue(!kind.wares().isEmpty() && kind.daily() > 0, name + " 没有货单");
            test.assertTrue(skins.add(kind.skin()), name + " 和别的掌柜穿同一张皮肤：" + kind.skin());
            test.assertTrue(calms.add(kind.calm()), name + " 和别的掌柜摆同一种站姿：" + kind.calm());
            var tones = EnumSet.noneOf(Tone.class);
            for (int morality : BANDS) {
                tones.add(MerchantStanding.judge(kind.leaning(), Reputation.of(morality)).tone());
            }
            var greetings = new java.util.HashSet<String>();
            for (var band : Band.values()) {
                String key = kind.key() + "greet." + band.key;
                need(test, zh, en, key);
                test.assertTrue(greetings.add(zh.get(key).getAsString()), name + " 两个品德段说同一句招呼：" + key);
            }
            for (var tone : tones) {
                if (tone != Tone.REFUSE) {
                    need(test, zh, en, kind.key() + "quote." + tone.key);
                    need(test, zh, en, kind.key() + "want." + tone.key);
                }
            }
            for (var suffix : List.of("name", "show", "sold", "broke", "gone", "cannot", "full", "empty", "leave",
                    "nothing", "poor", "bought")) {
                need(test, zh, en, kind.key() + suffix);
            }
            test.assertTrue(!ShopGoods.today(kind, java.util.UUID.randomUUID(), 0).isEmpty(), name + " 今天一样货也摆不出");
        }
        test.succeed();
    }

    private static void need(GameTestHelper test, JsonObject zh, JsonObject en, String key) {
        test.assertTrue(zh.has(key) && en.has(key), "缺台词 " + key);
    }

    private static JsonObject lang(String name) {
        var path = "/assets/" + MerchantsMod.MOD_ID + "/lang/" + name + ".json";
        try (var stream = ShopSeatGameTest.class.getResourceAsStream(path)) {
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (java.io.IOException | NullPointerException missing) {
            throw new IllegalStateException("读不到语言文件 " + path, missing);
        }
    }
}
