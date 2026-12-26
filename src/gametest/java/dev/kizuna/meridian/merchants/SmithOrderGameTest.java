package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.merchants.api.SmithOrders;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** 请铁匠定打：收料收定钱、给条子、到日子付尾款取货；钱不够、料不够都不动东西；丢条子、转手、换掌柜、名声坏了照样取得到。 */
public final class SmithOrderGameTest {
    private static final Identifier SMITH = Identifier.parse("meridian_merchants_gametest:whetter");
    private static final String SAY = "merchant.meridian_merchants.smith.";
    private static final int IRON = 70;
    private static final int LEATHER = 2;
    private static final int WAGE = 81;
    private static final int DEPOSIT = 41;
    private static final int MONEY = 200;
    /** 听到的定打单；各条用例同时跑，按客人分开看。 */
    private static final List<Heard> HEARD = new CopyOnWriteArrayList<>();

    private record Heard(UUID player, UUID keeper, Identifier order, UUID placed) { }

    static {
        SmithOrders.COMMISSIONED.register((player, keeper, order, placed) ->
                HEARD.add(new Heard(player.getUUID(), keeper.getUUID(), order.id(), placed.id())));
    }

    private static List<Heard> heard(ShopFixture f) {
        return HEARD.stream().filter(heard -> heard.player().equals(f.player.getUUID())).toList();
    }

    private static Item cash() {
        return item("meridian_currency:copper_cash");
    }

    private static String shop(ShopFixture f) {
        return PawnLedger.shop(f.settlement, f.kind.id());
    }

    private static List<SmithOrders.Placed> placed(ShopFixture f) {
        return SmithOrders.owned(f.player, shop(f));
    }

    private static void bring(ShopFixture f, int iron, int money) {
        f.carry(new ItemStack(Items.IRON_INGOT, iron), new ItemStack(Items.LEATHER, LEATHER), copper(money));
        f.greet();
    }

    /** 日子没法快进（全场共用一个时辰）：把账上这一单改成已经到日子。 */
    private static void finish(ShopFixture f) {
        var ledger = OrderLedger.get(f.level);
        for (var order : placed(f)) {
            ledger.close(order.id());
            var slip = ledger.take(order.shop(), order.owner(), order.goods(), order.balance(),
                    SmithOrders.now(f.level));
            var bag = f.player.getInventory();
            for (int slot = 0; slot < bag.getContainerSize(); slot++) {
                var held = bag.getItem(slot).get(OrderSlip.TYPE);
                if (held != null && held.id().equals(order.id())) {
                    bag.getItem(slot).set(OrderSlip.TYPE, new OrderSlip(slip.id(), slip.shop()));
                }
            }
        }
    }

    private static void order(ShopFixture f) {
        bring(f, IRON, MONEY);
        f.press(ShopCounter.ORDER);
        f.press(ShopCounter.COMMISSION);
    }

    @GameTest(maxTicks = 100)
    public void aCommissionTakesMaterialsAndDepositThenPaysOutOnTheDay(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            bring(f, IRON + 3, MONEY);
            f.press(ShopCounter.ORDER);
            test.assertTrue(f.counter().wage(f.player.getUUID()) == WAGE, "工钱不对");
            test.assertTrue(f.carried(Items.IRON_INGOT) == IRON + 3 && f.carried(cash()) == MONEY, "还没说定就动了东西");
            f.press(ShopCounter.COMMISSION);
            test.assertTrue(f.carried(Items.IRON_INGOT) == 3 && f.carried(Items.LEATHER) == 0, "料收得不对");
            test.assertTrue(f.carried(cash()) == MONEY - DEPOSIT && f.carried(OrderSlip.ITEM) == 1, "定钱或条子不对");
            var order = placed(f).getFirst();
            test.assertTrue(order.balance() == WAGE - DEPOSIT, "尾款不对：" + order.balance());
            test.assertTrue(heard(f).equals(List.of(new Heard(f.player.getUUID(), f.keeper.getUUID(),
                    Identifier.parse("meridian_merchants_gametest:a_helm"), order.id()))), "说定了没报出去：" + heard(f));
            long wait = order.ready() - SmithOrders.now(f.level);
            test.assertTrue(wait > TownShops.DAY && wait <= 2 * TownShops.DAY, "工期不对：" + wait);
            // 没到日子：取不走。
            f.press(ShopCounter.COLLECT);
            test.assertTrue(f.keys().contains(SAY + "not_ready") && f.carried(Items.IRON_HELMET) == 0, "没好就给了");
            test.assertTrue(!SmithOrders.fetch(f.player, order.id()), "没好也能从账上取");
            finish(f);
            f.greet();
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(f.carried(Items.IRON_HELMET) == 1 && f.carried(cash()) == MONEY - WAGE, "没给货或尾款不对");
            test.assertTrue(f.carried(OrderSlip.ITEM) == 0 && placed(f).isEmpty(), "取完了条子、账没销");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void shortOfMaterialsOrMoneyNothingMoves(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            bring(f, IRON - 1, MONEY);
            f.press(ShopCounter.ORDER);
            f.press(ShopCounter.COMMISSION);
            test.assertTrue(f.keys().contains(SAY + "missing") && f.carried(Items.IRON_INGOT) == IRON - 1
                    && f.carried(cash()) == MONEY && placed(f).isEmpty(), "料不够却动了东西");
            // 皮子在测试里算没处寻的料：换一句话说。
            f.carry(new ItemStack(Items.IRON_INGOT, IRON), copper(MONEY));
            f.greet();
            f.press(ShopCounter.ORDER);
            f.press(ShopCounter.COMMISSION);
            test.assertTrue(f.keys().contains(SAY + "scarce") && f.carried(Items.IRON_INGOT) == IRON
                    && f.carried(cash()) == MONEY && placed(f).isEmpty(), "缺没处寻的料，话不对或动了东西");
            bring(f, IRON, DEPOSIT - 1);
            f.press(ShopCounter.ORDER);
            f.press(ShopCounter.COMMISSION);
            test.assertTrue(f.keys().contains(f.kind.key() + "broke") && f.carried(Items.IRON_INGOT) == IRON
                    && f.carried(cash()) == DEPOSIT - 1 && placed(f).isEmpty(), "定钱不够却动了东西");
            test.assertTrue(heard(f).isEmpty(), "没说成也报了");
            // 尾款不够：货留在铺子里，条子还在。
            bring(f, IRON, DEPOSIT);
            f.press(ShopCounter.ORDER);
            f.press(ShopCounter.COMMISSION);
            finish(f);
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(f.carried(Items.IRON_HELMET) == 0 && f.carried(OrderSlip.ITEM) == 1
                    && placed(f).size() == 1, "尾款没付就给了货，或丢了单子");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theBoardsTurnOverAndEachHasItsOwnTerms(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            bring(f, IRON, MONEY);
            f.press(ShopCounter.ORDER);
            f.press(ShopCounter.OTHER);
            test.assertTrue(f.counter().wage(f.player.getUUID()) == 40, "没翻到下一样");
            f.press(ShopCounter.COMMISSION);
            var order = placed(f).getFirst();
            test.assertTrue(order.goods().is(Items.IRON_BOOTS) && order.balance() == 30
                    && f.carried(cash()) == MONEY - 10 && f.carried(Items.IRON_INGOT) == IRON - 4, "第二样的账不对");
            f.press(ShopCounter.OTHER);
            test.assertTrue(f.counter().wage(f.player.getUUID()) == WAGE, "翻完没回到头一样");
        }
        test.succeed();
    }

    @GameTest
    public void coinsAreNeverTakenAsMaterial(GameTestHelper test) {
        var names = SmithOrders.at(SMITH).stream().map(order -> order.id().getPath()).toList();
        test.assertTrue(names.equals(List.of("a_helm", "b_boots")), "拿铜钱当料的单子也登记上了：" + names);
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void aLostSlipDoesNotLoseTheWork(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            order(f);
            finish(f);
            // 存一遍再读：账还在。
            var ops = f.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var saved = OrderLedger.CODEC.encodeStart(ops, OrderLedger.get(f.level)).getOrThrow();
            var read = OrderLedger.CODEC.parse(ops, saved).getOrThrow().owned(shop(f), f.player.getUUID());
            test.assertTrue(read.size() == 1 && ItemStack.matches(read.getFirst().goods(), placed(f).getFirst().goods())
                    && read.getFirst().balance() == WAGE - DEPOSIT, "存档读回来不一样");
            // 条子丢了，本人照样取。
            f.carry(copper(MONEY));
            f.greet();
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(f.carried(Items.IRON_HELMET) == 1 && placed(f).isEmpty(), "丢了条子就取不到");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void whoeverHoldsTheSlipCanCollect(GameTestHelper test) {
        try (var f = new ShopFixture(test, SMITH, 0)) {
            var other = java.util.UUID.randomUUID();
            var goods = new ItemStack(Items.IRON_HELMET);
            var order = OrderLedger.get(f.level).take(shop(f), other, goods, 5, SmithOrders.now(f.level));
            f.carry(copper(MONEY));
            f.greet();
            test.assertTrue(f.counter().press(f.player, ShopCounter.COLLECT).isPresent(), "没条子也能取别人的");
            f.carry(OrderSlip.write(order, 2, copper(5).getHoverName()), copper(MONEY));
            f.greet();
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(f.carried(Items.IRON_HELMET) == 1 && f.carried(cash()) == MONEY - 5
                    && f.carried(OrderSlip.ITEM) == 0, "凭条子取不到");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void aSmithWhoShunsYouStillHandsOverWhatYouOrdered(GameTestHelper test) {
        try (var f = new ShopFixture(test, ShopFixture.UPRIGHT, -90)) {
            f.carry(copper(MONEY));
            OrderLedger.get(f.level).take(shop(f), f.player.getUUID(), new ItemStack(Items.IRON_HELMET), 5,
                    SmithOrders.now(f.level));
            f.greet();
            test.assertTrue(f.keys().contains(SAY + "honour"), "没说认账的话");
            test.assertTrue(f.counter().press(f.player, ShopCounter.LOOK).isPresent(), "不做他生意却让看货");
            f.press(ShopCounter.COLLECT);
            f.press(ShopCounter.FETCH);
            test.assertTrue(f.carried(Items.IRON_HELMET) == 1 && f.carried(cash()) == MONEY - 5, "名声坏了就扣着货");
        }
        test.succeed();
    }
}
