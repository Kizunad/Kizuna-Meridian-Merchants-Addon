package dev.kizuna.meridian.merchants;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.kizuna.meridian.wildhouses.api.WildHouse;
import dev.kizuna.meridian.wildhouses.api.WildSettlement;
import dev.kizuna.meridian.wildhouses.api.WildSettlements;
import dev.kizuna.meridian.wildhouses.world.SettlementRegistry;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.AABB;

/**
 * 用户 12-19「野外建筑都没 npc」：正式那份饮马驿站落了地、登记过，却还没配过掌柜（0.1.0 旧档就是这样），
 * 玩家走进去，三位掌柜各到自己那间屋里；巡看多少遍都还是三位。
 */
public final class StationKeepersGameTest {
    private static final List<String> SHIPPED = List.of("apothecary", "weaponsmith", "bookseller");
    private static final String STRUCTURE = "/data/meridian_wild_houses/worldgen/structure/yinma_post.json";
    /** 驿站比测试场地大得多，架在半空，不压别的用例。 */
    private static final int ALOFT = 120;

    @GameTest(maxTicks = 400)
    public void walkingIntoAStationSeatsEachKeeperInTheirOwnHouseOnce(GameTestHelper test) {
        var level = test.getLevel();
        var origin = test.absolutePos(BlockPos.ZERO).above(ALOFT);
        var template = level.getStructureManager().get(Identifier.parse("meridian_wild_houses:yinma_post/station"))
                .orElseThrow(() -> new IllegalStateException("没有驿站模板"));
        var size = template.getSize();
        var bounds = BoundingBox.fromCorners(origin, origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1));
        force(level, bounds, true);
        template.placeInWorld(level, origin, origin, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_CLIENTS);
        var id = "gametest@station/" + origin.asLong();
        var station = new WildSettlement(id, WildSettlements.YINMA_POST, bounds.getCenter(), bounds, houses(origin));
        SettlementRegistry.of(level).record(station);
        var shops = TownShops.get(level);
        for (var name : SHIPPED) {
            test.assertTrue(shops.shop(TownShops.merchantId(id, kind(name).id())).isEmpty(), "还没人来过就配了 " + name);
        }
        var shop = new ShopFixture(test, ShopFixture.NEUTRAL, 0);
        shop.player.setPos(bounds.getCenter().getX(), bounds.getCenter().getY(), bounds.getCenter().getZ());
        test.onEachTick(() -> shops.patrol(level, shop.player));
        // 屋子所在的区块载好、开始跑实体以后才坐得下，所以等一等再数。
        test.runAfterDelay(300, () -> {
            try {
                for (var name : SHIPPED) {
                    var kind = kind(name);
                    var house = station.house(kind.house()).orElseThrow();
                    var keeper = level.getEntity(TownShops.merchantId(id, kind.id()));
                    test.assertTrue(keeper instanceof Mob mob && mob.isAlive(), name + " 没来");
                    test.assertTrue(house.contains(keeper.blockPosition()), name + " 不在 " + house.id() + " 里，在 " + keeper.blockPosition());
                }
                var seated = level.getEntitiesOfClass(Mob.class, AABB.of(bounds), mob -> mob.entityTags().contains(TownShops.KEEPER));
                test.assertTrue(seated.size() == SHIPPED.size(), "巡看了三百遍，掌柜有 " + seated.size() + " 位");
                seated.forEach(Mob::discard);
            } finally {
                shop.close();
                force(level, bounds, false);
            }
            test.succeed();
        });
    }

    private static MerchantKind kind(String name) {
        return MerchantKinds.get(Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, name)).orElseThrow();
    }

    /** 照正式结构数据把各屋摆到 origin 上（不转向）。 */
    private static List<WildHouse> houses(BlockPos origin) {
        try (var stream = WildSettlements.class.getResourceAsStream(STRUCTURE)) {
            var data = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var out = new ArrayList<WildHouse>();
            for (var each : data.getAsJsonArray("houses")) {
                var house = each.getAsJsonObject();
                var from = at(origin, house.getAsJsonArray("offset"));
                var to = at(from, house.getAsJsonArray("size")).offset(-1, -1, -1);
                out.add(new WildHouse(house.get("id").getAsString(), BoundingBox.fromCorners(from, to),
                        at(origin, house.getAsJsonArray("entrance")), Direction.byName(house.get("facing").getAsString()),
                        house.get("door").getAsBoolean()));
            }
            return out;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static BlockPos at(BlockPos from, JsonArray xyz) {
        return from.offset(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
    }

    private static void force(ServerLevel level, BoundingBox box, boolean on) {
        for (int x = box.minX() >> 4; x <= box.maxX() >> 4; x++) {
            for (int z = box.minZ() >> 4; z <= box.maxZ() >> 4; z++) {
                level.setChunkForced(x, z, on);
            }
        }
    }
}
