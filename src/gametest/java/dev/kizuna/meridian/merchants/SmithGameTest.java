package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.human.fabric.HumanWhetstone;
import dev.kizuna.meridian.human.server.HumanWhetstoneRules;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;

/** 铁匠磨刀：收钱、收兵器、走到砧前磨、当面交还；磨不动的回炉；挨打、走开、换掌柜都不丢兵器。 */
public final class SmithGameTest {
    private static final Identifier WHETTER = Identifier.parse("meridian_merchants_gametest:whetter");
    private static final String SMITH = "merchant.meridian_merchants.smith.";
    private static final int MONEY = 200;
    private static final int WORN = 200;
    private static final BlockPos POST = new BlockPos(2, 2, 2);
    private static final BlockPos ANVIL = new BlockPos(6, 2, 5);

    private static ShopFixture shop(GameTestHelper test) {
        var level = test.getLevel();
        for (var pos : BlockPos.betweenClosed(0, 1, 0, 7, 1, 7)) {
            level.setBlockAndUpdate(test.absolutePos(pos), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(test.absolutePos(ANVIL), Blocks.ANVIL.defaultBlockState());
        return new ShopFixture(test, WHETTER, 0, test.absolutePos(POST));
    }

    private static ItemStack blade(ShopFixture f, int sharpened) {
        var blade = new ItemStack(Items.IRON_SWORD);
        blade.setDamageValue(WORN);
        blade.enchant(f.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 3);
        if (sharpened > 0) {
            blade.set(HumanWhetstone.SHARPENED, sharpened);
        }
        return blade;
    }

    private static int worn() {
        int count = 0;
        while (!HumanWhetstoneRules.configured().exhausted(count)) {
            count++;
        }
        return count;
    }

    private static void hold(ShopFixture f, ItemStack stack, int money) {
        f.carry(stack, copper(money));
        // 空手时铜钱会占第 0 格，换到末一格才真是空着手。
        f.player.getInventory().setSelectedSlot(stack.isEmpty() ? 8 : 0);
        f.greet();
    }

    private static Item cash() {
        return item("meridian_currency:copper_cash");
    }

    private static String key(ShopFixture f) {
        return PawnLedger.shop(f.settlement, f.kind.id());
    }

    private static List<SmithLedger.Job> jobs(ShopFixture f) {
        return SmithLedger.get(f.level).owned(key(f), f.player.getUUID());
    }

    private static ItemStack sword(ShopFixture f) {
        var bag = f.player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            if (bag.getItem(slot).is(Items.IRON_SWORD)) {
                return bag.getItem(slot);
            }
        }
        return ItemStack.EMPTY;
    }

    /** 每刻记下他播的那段和两只手里的东西；拿到的只能是影子。 */
    private static final class Hands {
        private final Set<String> seen = new LinkedHashSet<>();

        void look(GameTestHelper test, ShopFixture f) {
            var main = f.keeper.getMainHandItem();
            var off = f.keeper.getOffhandItem();
            for (var held : List.of(main, off)) {
                test.assertTrue(held.isEmpty() || SmithBench.prop(held), "铁匠手里拿的是真东西，能被打落：" + held);
            }
            MobAnimationServer.snapshot(f.keeper).stream().filter(request -> request.hasPlay())
                    .map(request -> request.getPlay().getAnimationId()).filter(clip -> clip.contains("smith_"))
                    .forEach(clip -> seen.add(clip.replace("_robed", "") + " " + name(main) + "," + name(off)));
        }

        void saw(GameTestHelper test, String... wanted) {
            for (var line : wanted) {
                test.assertTrue(seen.contains(line), "没有这一步：" + line + "，见到的是 " + seen);
            }
        }

        private static String name(ItemStack held) {
            if (held.isEmpty()) {
                return "空";
            }
            return switch (held.get(DataComponents.ITEM_MODEL).getPath()) {
                case "iron_sword" -> "剑";
                case "smith_whetstone" -> "石";
                case "smith_hammer" -> "锤";
                default -> held.toString();
            };
        }
    }

    @GameTest(maxTicks = 1200)
    public void theSmithWorksAtTheAnvilAndHandsTheBladeBack(GameTestHelper test) {
        var f = shop(test);
        var expected = blade(f, 1);
        expected.setDamageValue(WORN - 100);
        hold(f, blade(f, 0), MONEY);
        f.press(ShopCounter.WHET);
        long fee = f.counter().fee(f.player.getUUID());
        test.assertTrue(fee == 30, "工钱不对：" + fee);
        test.assertTrue(f.carried(Items.IRON_SWORD) == 1, "还没谈妥就把剑收走了");
        f.press(ShopCounter.ENTRUST);
        test.assertTrue(f.carried(Items.IRON_SWORD) == 0 && f.carried(cash()) == MONEY - fee, "没收剑或没收钱");
        var hands = new Hands();
        var anvil = test.absolutePos(ANVIL);
        boolean[] seen = new boolean[1];
        test.onEachTick(() -> {
            hands.look(test, f);
            if (MerchantsMod.BENCH.phase(f.keeper).filter(SmithBench.Phase.WORKING::equals).isPresent() && !seen[0]) {
                seen[0] = true;
                test.assertTrue(f.keeper.blockPosition().distManhattan(anvil) <= 1, "没走到砧前就开工，在 "
                        + f.keeper.blockPosition() + "，砧在 " + anvil);
                test.assertTrue(f.keeper.entityTags().contains(SmithBench.WHET_WORK), "干活没有打磨刀的标签");
                test.assertTrue(f.keeper.entityTags().stream().noneMatch(tag -> tag.startsWith(TownShops.CALM_PREFIX)),
                        "干活时还留着站姿的标签，磨到一半会歇手");
                f.greet();
                test.assertTrue(f.keys().contains(SMITH + "busy"), "手上有活还接着谈买卖");
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(seen[0] && !MerchantsMod.BENCH.busy(f.keeper), "还没收工");
            test.assertTrue(ItemStack.matches(sword(f), expected), "还回来的不对：" + sword(f));
            hands.saw(test, "gesture_smith_take 剑,空", "idle_smith_whet_enter 剑,石", "idle_smith_whet 剑,石",
                    "gesture_smith_sight 剑,石", "idle_smith_whet_exit 剑,空", "gesture_smith_hand_back 剑,空",
                    "gesture_smith_hand_back 空,空");
            test.assertTrue(jobs(f).isEmpty() && f.keeper.getMainHandItem().isEmpty(), "还完了账上、手里还有");
            test.assertTrue(f.keeper.blockPosition().equals(test.absolutePos(POST)), "没回柜台，在 " + f.keeper.blockPosition());
            test.assertTrue(f.keeper.entityTags().contains(TownShops.CALM_PREFIX + "arms_folded")
                    && !f.keeper.entityTags().contains(SmithBench.AT_WORK), "收工没换回平日的站姿");
            f.close();
        });
    }

    /** 客人堵在过道里：铁匠开口请他让，让开了照样走到砧前才开工。 */
    @GameTest(maxTicks = 1200)
    public void aCustomerInTheWayIsAskedToMove(GameTestHelper test) {
        var f = shop(test);
        // 柜台三面是墙，只剩客人站着的那一格能出去。假玩家挡不住人，那一格拿玻璃替客人的身子堵死；
        // 客人得一直看着他：没人看着，铁匠会直接到砧前。
        for (var pos : BlockPos.betweenClosed(1, 2, 1, 3, 3, 3)) {
            if (pos.getZ() != POST.getZ() || pos.getX() < POST.getX()) {
                test.setBlock(pos, Blocks.STONE);
            }
        }
        hold(f, blade(f, 1), MONEY);
        f.press(ShopCounter.WHET);
        f.press(ShopCounter.ENTRUST);
        var gap = POST.east();
        test.setBlock(gap, Blocks.GLASS);
        test.setBlock(gap.above(), Blocks.GLASS);
        f.player.setYRot(90);
        var anvil = test.absolutePos(ANVIL);
        boolean[] moved = new boolean[1];
        test.onEachTick(() -> {
            if (!moved[0] && f.keys().contains(SMITH + "make_way")) {
                moved[0] = true;
                test.setBlock(gap, Blocks.AIR);
                test.setBlock(gap.above(), Blocks.AIR);
                var aside = test.absolutePos(new BlockPos(6, 2, 1));
                f.player.setPos(aside.getX() + 0.5, aside.getY(), aside.getZ() + 0.5);
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(moved[0], "客人挡着路，铁匠没请他让；他在 " + f.keeper.blockPosition() + "，正 "
                    + MerchantsMod.BENCH.phase(f.keeper));
            test.assertTrue(MerchantsMod.BENCH.phase(f.keeper).filter(SmithBench.Phase.WORKING::equals).isPresent(), "还没开工");
            test.assertTrue(f.keeper.blockPosition().distManhattan(anvil) <= 1, "让开了还在半路开工，在 " + f.keeper.blockPosition());
            f.close();
        });
    }

    @GameTest(maxTicks = 1200)
    public void aBladeTheStoneCannotHelpGoesBackInTheFire(GameTestHelper test) {
        var f = shop(test);
        var expected = blade(f, 0);
        expected.setDamageValue(0);
        hold(f, blade(f, worn()), MONEY);
        f.press(ShopCounter.WHET);
        test.assertTrue(f.counter().fee(f.player.getUUID()) == 120, "回炉的工钱不对");
        f.press(ShopCounter.ENTRUST);
        var hands = new Hands();
        test.onEachTick(() -> hands.look(test, f));
        test.succeedWhen(() -> {
            test.assertTrue(ItemStack.matches(sword(f), expected), "回炉还回来的不对：" + sword(f));
            hands.saw(test, "idle_smith_reforge_enter 剑,空", "idle_smith_reforge_enter 空,剑", "idle_smith_reforge_enter 锤,剑",
                    "idle_smith_reforge 锤,剑", "idle_smith_reforge_exit 锤,剑", "idle_smith_reforge_exit 空,剑",
                    "idle_smith_reforge_exit 剑,空", "gesture_smith_hand_back 剑,空", "gesture_smith_hand_back 空,空");
            f.close();
        });
    }

    @GameTest(maxTicks = 100)
    public void whatHeWillNotTakeStaysInYourHand(GameTestHelper test) {
        try (var f = shop(test)) {
            var cases = List.of(ItemStack.EMPTY, new ItemStack(Items.DIRT), new ItemStack(Items.IRON_SWORD),
                    new ItemStack(item("meridian_story:grave_sword")));
            var lines = List.of("empty_hand", "unwanted", "keen", "declined");
            for (int i = 0; i < cases.size(); i++) {
                hold(f, cases.get(i), MONEY);
                f.press(ShopCounter.WHET);
                test.assertTrue(f.keys().contains(SMITH + lines.get(i)), "没说 " + lines.get(i));
                test.assertTrue(f.counter().press(f.player, ShopCounter.ENTRUST).isPresent(), lines.get(i) + " 也让交");
            }
            // 钱不够：什么都不动。
            hold(f, blade(f, 0), 10);
            f.press(ShopCounter.WHET);
            f.press(ShopCounter.ENTRUST);
            test.assertTrue(f.keys().contains(f.kind.key() + "broke") && f.carried(Items.IRON_SWORD) == 1
                    && f.carried(cash()) == 10 && jobs(f).isEmpty(), "钱不够却动了东西");
            // 谈妥以后换了手里的东西：重新看，不收。
            hold(f, blade(f, 0), MONEY);
            f.press(ShopCounter.WHET);
            f.player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
            f.press(ShopCounter.ENTRUST);
            test.assertTrue(f.carried(Items.DIAMOND) == 1 && f.carried(cash()) == MONEY && jobs(f).isEmpty(),
                    "换了东西也收");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void aBlowMidWorkLosesNothing(GameTestHelper test) {
        try (var f = shop(test)) {
            hold(f, blade(f, 0), MONEY);
            f.press(ShopCounter.WHET);
            f.press(ShopCounter.ENTRUST);
            f.keeper.hurtServer((ServerLevel) f.keeper.level(), f.level.damageSources().generic(), 1);
            test.assertTrue(f.keeper.getMainHandItem().isEmpty() && !MerchantsMod.BENCH.busy(f.keeper), "挨了打还攥着剑");
            test.assertTrue(jobs(f).size() == 1 && f.carried(Items.IRON_SWORD) == 0, "剑没在账上");
            var ledger = SmithLedger.get(f.level);
            test.assertTrue(ledger.ready(key(f), f.player.getUUID(), SmithLedger.now(f.level)).isEmpty(), "没磨完就能拿");
            // 存一遍再读：账还在，兵器一样。
            var saved = SmithLedger.CODEC.encodeStart(f.level.registryAccess().createSerializationContext(JsonOps.INSTANCE),
                    ledger).getOrThrow();
            var read = SmithLedger.CODEC.parse(f.level.registryAccess().createSerializationContext(JsonOps.INSTANCE),
                    saved).getOrThrow().owned(key(f), f.player.getUUID());
            test.assertTrue(read.size() == 1 && ItemStack.matches(read.getFirst().goods(), jobs(f).getFirst().goods()),
                    "存档读回来不一样");
            // 磨好以后换了掌柜：账认铺子不认人，搭话就还，不做他生意也还。
            ledger.finish(jobs(f).getFirst().id(), SmithLedger.now(f.level));
            TownShops.get(f.level).slain(f.level, f.keeper, java.util.Optional.empty());
            test.assertTrue(MerchantsMod.BENCH.collect(f.player, f.keeper, key(f)) == 1
                    && sword(f).getDamageValue() == WORN - 100 && jobs(f).isEmpty(), "换了掌柜不认账");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void aBladeLeftBehindIsReturnedAtTheNextVisit(GameTestHelper test) {
        try (var f = shop(test)) {
            var job = SmithLedger.get(f.level).take(key(f), f.player.getUUID(), blade(f, 1), false,
                    SmithLedger.now(f.level));
            f.carry(copper(MONEY));
            f.greet();
            test.assertTrue(f.carried(Items.IRON_SWORD) == 1 && jobs(f).isEmpty(), "再来没还 " + job.id());
            test.assertTrue(f.keys().contains(SMITH + "whetted"), "还剑没说话");
        }
        test.succeed();
    }

    /** 铁匠忙着：来人只听一声「手上有活」，当天的招呼留着；有定货的照样取走；谈到一半的也先放下。 */
    @GameTest(maxTicks = 100)
    public void aBusySmithStillOwesYouAGreetingAndYourGoods(GameTestHelper test) {
        try (var f = shop(test)) {
            var id = f.player.getUUID();
            var midway = new ShopCounter();
            hold(f, blade(f, 0), MONEY);
            f.press(midway, ShopCounter.WHET);
            f.press(ShopCounter.WHET);
            f.press(ShopCounter.ENTRUST);
            test.assertTrue(midway.press(f.player, ShopCounter.ENTRUST).isEmpty() && midway.step(id) == -1,
                    "手上有活还接着谈");
            // 换成一位刚走近的客人。
            var counter = new ShopCounter();
            long greetings = greetings(f);
            long busy = f.keys().stream().filter((SMITH + "busy")::equals).count();
            for (int i = 0; i < 3; i++) {
                counter.tick(f.player);
            }
            test.assertTrue(greetings(f) == greetings
                    && f.keys().stream().filter((SMITH + "busy")::equals).count() == busy + 1, "忙着时该恰好说一声：" + f.keys());
            OrderLedger.get(f.level).take(key(f), id, new ItemStack(Items.IRON_HELMET), 5,
                    dev.kizuna.meridian.merchants.api.SmithOrders.now(f.level));
            counter.greet(f.player, f.keeper);
            test.assertTrue(counter.press(f.player, ShopCounter.TRADE).isPresent(), "忙着还给看货");
            test.assertTrue(counter.press(f.player, ShopCounter.COLLECT).isEmpty()
                    && counter.press(f.player, ShopCounter.FETCH).isEmpty() && f.carried(Items.IRON_HELMET) == 1,
                    "忙着就取不到定货");
            test.assertTrue(MerchantsMod.BENCH.busy(f.keeper) && jobs(f).size() == 1, "取个货把手上的活弄没了");
            test.assertTrue(counter.press(f.player, ShopCounter.LEAVE).isEmpty(), "走不开");
            f.keeper.hurtServer((ServerLevel) f.keeper.level(), f.level.damageSources().generic(), 1);
            test.assertFalse(MerchantsMod.BENCH.busy(f.keeper), "挨了打还没撂下活");
            counter.tick(f.player);
            counter.tick(f.player);
            test.assertTrue(greetings(f) == greetings + 1, "忙完了没有正经招呼一次");
        }
        test.succeed();
    }

    private static long greetings(ShopFixture f) {
        return f.keys().stream().filter(line -> line.startsWith(f.kind.key() + "greet.")).count();
    }
}
