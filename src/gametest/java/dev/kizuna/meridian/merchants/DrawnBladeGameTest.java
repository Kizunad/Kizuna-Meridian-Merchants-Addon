package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import dev.kizuna.backpack3d.api.WornAccessories;
import dev.kizuna.backpack3d.item.AccessoryItems;
import dev.kizuna.backpack3d.item.AccessoryLayers;
import dev.kizuna.backpack3d.protocol.StackCodec;
import dev.kizuna.backpack3d.protocol.Volumes;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.QuickSlotRef;
import dev.kizuna.backpack3d.protocol.pb.VolumeProtocol.WornAccessory;
import dev.kizuna.backpack3d.server.HeldRedirect;
import dev.kizuna.backpack3d.server.PlayerStorage;
import dev.kizuna.backpack3d.service.TransferService;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 剑从背上的剑匣里拔在手里，拿去磨、拿去当：交出去的就是这一把，原版快捷栏选中那一格的东西不动。 */
public final class DrawnBladeGameTest {
    private static final Identifier WHETTER = Identifier.parse("meridian_merchants_gametest:whetter");
    private static final Identifier PAWNER = Identifier.parse("meridian_merchants_gametest:pawner");
    private static final Identifier CASE = Identifier.parse("bs3d_quickbar:sword_case");
    private static final int WORN = 125;
    private static final int MONEY = 200;
    /** 原版选中格里压着的一叠，被错拿时看得出来。 */
    private static final int LOAVES = 8;
    /** 进服后身体接好要几刻。 */
    private static final int READY = 10;
    /** 拔剑整段 25 刻，身体再差也只放慢到 1.5 倍。 */
    private static final int DRAWN = READY + 50;

    private static ItemStack blade() {
        var blade = new ItemStack(Items.IRON_SWORD);
        blade.setDamageValue(WORN);
        return blade;
    }

    /** 背上剑匣、插一把旧剑，走正式入口拔到手里，再接着往下做。 */
    private static void drawn(GameTestHelper test, Identifier keeper, int money, Consumer<ShopFixture> then) {
        var f = new ShopFixture(test, keeper, 0);
        var registries = f.player.registryAccess();
        var swords = AccessoryItems.create(CASE);
        AccessoryItems.setContents(swords, List.of(blade(), ItemStack.EMPTY), registries);
        var id = AccessoryItems.identity(swords);
        // 穿戴是前置状态，直接写存档。
        var storage = (PlayerStorage) f.player;
        var data = storage.bs3d$getInventory();
        storage.bs3d$setInventory(data.toBuilder().setFormatVersion(TransferService.SAVE_VERSION)
                .setRevision(data.getRevision() + 1)
                .addWornAccessories(WornAccessory.newBuilder().setId(id).setStackNbt(StackCodec.encode(swords, registries))
                        .setLayer(AccessoryLayers.BACK_RIGHT).setBaseSize(Volumes.UNIT))
                .build());
        f.carry(new ItemStack(Items.BREAD, LOAVES), copper(money));
        f.player.getInventory().setSelectedSlot(0);
        test.runAfterDelay(READY, () -> HeldRedirect.switchBar(f.player, true,
                QuickSlotRef.newBuilder().setAccessory(id).setSlot(0).build()));
        test.runAfterDelay(DRAWN, () -> {
            try (f) {
                test.assertTrue(ItemStack.matches(f.player.getMainHandItem(), blade()),
                        "剑没拔到手里：" + f.player.getMainHandItem());
                f.greet();
                then.accept(f);
            }
            test.succeed();
        });
    }

    private static ItemStack cased(ShopFixture f) {
        return WornAccessories.slots(f.player).getFirst().stack();
    }

    private static int cash(ShopFixture f) {
        return f.carried(item("meridian_currency:copper_cash"));
    }

    private static List<PawnLedger.Pledge> pledges(ShopFixture f) {
        return PawnLedger.get(f.level).owned(PawnLedger.shop(f.settlement, f.kind.id()), f.player.getUUID(),
                f.level.getOverworldClockTime());
    }

    private static boolean loavesUntouched(ShopFixture f) {
        var slot = f.player.getInventory().getItem(0);
        return slot.is(Items.BREAD) && slot.getCount() == LOAVES;
    }

    @GameTest(maxTicks = DRAWN + 40)
    public void theSmithTakesTheBladeDrawnFromTheCase(GameTestHelper test) {
        drawn(test, WHETTER, MONEY, f -> {
            f.press(ShopCounter.WHET);
            f.press(ShopCounter.ENTRUST);
            var jobs = SmithLedger.get(f.level).owned(PawnLedger.shop(f.settlement, f.kind.id()), f.player.getUUID());
            test.assertTrue(loavesUntouched(f), "快捷栏那一格被拿走了：" + f.player.getInventory().getItem(0));
            test.assertTrue(cased(f).isEmpty() && f.player.getMainHandItem().isEmpty(), "钱付了，剑还在匣里：" + cased(f));
            test.assertTrue(jobs.size() == 1 && jobs.getFirst().goods().is(Items.IRON_SWORD), "账上记的不是这把剑：" + jobs);
            test.assertTrue(cash(f) == MONEY - 30, "工钱不对，剩 " + cash(f));
        });
    }

    @GameTest(maxTicks = DRAWN + 40)
    public void withoutTheFeeTheBladeStaysInHand(GameTestHelper test) {
        drawn(test, WHETTER, 0, f -> {
            f.press(ShopCounter.WHET);
            f.press(ShopCounter.ENTRUST);
            test.assertTrue(ItemStack.matches(f.player.getMainHandItem(), blade())
                    && ItemStack.matches(cased(f), blade()), "没成交，剑没放回原处：" + cased(f));
            test.assertTrue(loavesUntouched(f) && f.carried(Items.IRON_SWORD) == 0, "没成交，背包变了");
        });
    }

    @GameTest(maxTicks = DRAWN + 40)
    public void thePawnshopTakesTheBladeDrawnFromTheCase(GameTestHelper test) {
        drawn(test, PAWNER, 0, f -> {
            f.press(ShopCounter.PAWN);
            long loan = f.counter().loan(f.player.getUUID());
            f.press(ShopCounter.PLEDGE);
            var pledges = pledges(f);
            test.assertTrue(loan > 0 && cash(f) == loan, "当价 " + loan + "，到手 " + cash(f));
            test.assertTrue(pledges.size() == 1 && ItemStack.matches(pledges.getFirst().goods(), blade()),
                    "账上记的不是这把剑：" + pledges);
            test.assertTrue(cased(f).isEmpty() && f.carried(Items.IRON_SWORD) == 0, "当出去了，剑还在身上");
            test.assertTrue(loavesUntouched(f) && f.carried(PawnTicket.ITEM) == 1, "快捷栏那一格变了，或没给票");
        });
    }

    /** 身上腾不出一格：当不成，剑留在手里，一样东西都不丢。 */
    @GameTest(maxTicks = DRAWN + 40)
    public void aFullBagLeavesTheBladeInHand(GameTestHelper test) {
        drawn(test, PAWNER, 0, f -> {
            var bag = f.player.getInventory();
            for (int slot = 1; slot < Inventory.INVENTORY_SIZE; slot++) {
                bag.setItem(slot, new ItemStack(Items.STONE, 64));
            }
            f.press(ShopCounter.PAWN);
            f.press(ShopCounter.PLEDGE);
            test.assertTrue(ItemStack.matches(cased(f), blade()) && f.carried(Items.IRON_SWORD) == 0, "剑没留在原处");
            test.assertTrue(loavesUntouched(f) && cash(f) == 0
                    && pledges(f).isEmpty(), "没当成却动了账");
        });
    }
}
