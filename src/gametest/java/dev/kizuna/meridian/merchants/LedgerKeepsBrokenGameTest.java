package dev.kizuna.meridian.merchants;

import com.mojang.serialization.Codec;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 三本账里有一条的物品没了：别的照常读，那一条原样写回存档；物品回来了又读得出。 */
public final class LedgerKeepsBrokenGameTest {
    private static final String SHOP = "gametest@broken/shop";
    private static final UUID OWNER = new UUID(11, 13);
    private static final String GONE = "meridian_merchants_gametest:gone";

    private static <T> T read(GameTestHelper test, Codec<T> codec, Tag saved) {
        return codec.parse(test.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE), saved)
                .getOrThrow();
    }

    private static <T> Tag write(GameTestHelper test, Codec<T> codec, T ledger) {
        return codec.encodeStart(test.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE), ledger)
                .getOrThrow();
    }

    /** 把账上唯一一条抄一份，换个号、换成没有的物品。 */
    private static CompoundTag breakOne(ListTag entries) {
        var broken = (CompoundTag) entries.getFirst().copy();
        broken.putString("id", new UUID(17, 19).toString());
        ((CompoundTag) broken.get("goods")).putString("id", GONE);
        entries.add(broken);
        return broken;
    }

    private static CompoundTag mended(CompoundTag broken) {
        var mended = broken.copy();
        ((CompoundTag) mended.get("goods")).putString("id", "minecraft:iron_sword");
        return mended;
    }

    @GameTest
    public void aSmithsJobOutlivesItsItem(GameTestHelper test) {
        var ledger = read(test, SmithLedger.CODEC, new ListTag());
        ledger.take(SHOP, OWNER, new ItemStack(Items.IRON_SWORD), false, 5);
        var saved = (ListTag) write(test, SmithLedger.CODEC, ledger);
        var broken = breakOne(saved);
        var read = read(test, SmithLedger.CODEC, saved);
        test.assertTrue(read.owned(SHOP, OWNER).size() == 1, "坏了一条，好的也没读出来");
        test.assertTrue(((ListTag) write(test, SmithLedger.CODEC, read)).contains(broken), "坏的那条没原样写回");
        var back = new ListTag();
        back.add(mended(broken));
        test.assertTrue(read(test, SmithLedger.CODEC, back).owned(SHOP, OWNER).size() == 1, "物品回来了还读不出");
        test.succeed();
    }

    @GameTest
    public void anOrderOutlivesItsItem(GameTestHelper test) {
        var ledger = read(test, OrderLedger.CODEC, new ListTag());
        ledger.take(SHOP, OWNER, new ItemStack(Items.IRON_HELMET), 40, 5);
        var saved = (ListTag) write(test, OrderLedger.CODEC, ledger);
        var broken = breakOne(saved);
        var read = read(test, OrderLedger.CODEC, saved);
        test.assertTrue(read.owned(SHOP, OWNER).size() == 1, "坏了一条，好的也没读出来");
        test.assertTrue(((ListTag) write(test, OrderLedger.CODEC, read)).contains(broken), "坏的那条没原样写回");
        test.succeed();
    }

    @GameTest
    public void aPledgeOutlivesItsItem(GameTestHelper test) {
        var empty = new CompoundTag();
        empty.put("pledges", new ListTag());
        empty.put("visits", new CompoundTag());
        var ledger = read(test, PawnLedger.CODEC, empty);
        ledger.take(SHOP, OWNER, new ItemStack(Items.IRON_SWORD), 100, 50);
        var saved = (CompoundTag) write(test, PawnLedger.CODEC, ledger);
        var broken = breakOne((ListTag) saved.get("pledges"));
        var read = read(test, PawnLedger.CODEC, saved);
        test.assertTrue(read.owned(SHOP, OWNER, 0).size() == 1 && read.visits(SHOP, OWNER) == 1, "坏了一条，好的也没读出来");
        var again = (CompoundTag) write(test, PawnLedger.CODEC, read);
        test.assertTrue(((ListTag) again.get("pledges")).contains(broken), "坏的那条没原样写回");
        test.succeed();
    }
}
