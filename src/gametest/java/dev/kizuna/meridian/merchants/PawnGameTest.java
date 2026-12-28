package dev.kizuna.meridian.merchants;

import static dev.kizuna.meridian.merchants.ShopFixture.copper;
import static dev.kizuna.meridian.merchants.ShopFixture.item;

import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.merchants.api.TravellingStalls;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantments;

/** 当铺：原物连附魔、耐久、里头的东西一起存、一起赎；丢票、过期、换掌柜、不做生意都有说法。 */
public final class PawnGameTest {
    private static final Identifier PAWNER = Identifier.parse("meridian_merchants_gametest:pawner");
    private static final Identifier UPRIGHT_PAWNER = Identifier.parse("meridian_merchants_gametest:upright_pawner");
    private static final Identifier ROADSIDE = Identifier.parse("meridian_merchants_gametest:roadside");
    private static final String PAWN = "merchant.meridian_merchants.pawn.";
    private static final int GOOD = 40;
    private static final int SAINT = 100;
    private static final int MONEY = 600;
    private static final int WORN = 125;

    private static Item cash() {
        return item("meridian_currency:copper_cash");
    }

    /** 一把用旧了一半、附了魔、里头还塞着东西的剑。 */
    private static ItemStack blade(ShopFixture f) {
        var blade = new ItemStack(Items.IRON_SWORD);
        blade.setDamageValue(WORN);
        blade.enchant(f.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 3);
        blade.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 5))));
        return blade;
    }

    /** 手里拿着这件去当，返回当价。 */
    private static long pawn(ShopFixture f, ItemStack goods) {
        f.player.getInventory().setItem(f.player.getInventory().getSelectedSlot(), goods.copy());
        f.greet();
        f.press(ShopCounter.PAWN);
        long loan = f.counter().loan(f.player.getUUID());
        f.press(ShopCounter.PLEDGE);
        return loan;
    }

    private static boolean carries(ShopFixture f, ItemStack goods) {
        var bag = f.player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            if (ItemStack.matches(bag.getItem(slot), goods)) {
                return true;
            }
        }
        return false;
    }

    private static String shop(ShopFixture f) {
        return PawnLedger.shop(f.settlement, f.kind.id());
    }

    private static List<PawnLedger.Pledge> pledges(ShopFixture f) {
        return PawnLedger.get(f.level).owned(shop(f), f.player.getUUID(), f.level.getOverworldClockTime());
    }

    @GameTest(maxTicks = 100)
    public void theTicketBringsBackTheVeryThing(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry();
            var blade = blade(f);
            long loan = pawn(f, blade);
            test.assertTrue(loan == 100 && f.carried(cash()) == loan, "当价不对：" + loan + "，到手 " + f.carried(cash()));
            test.assertTrue(f.carried(Items.IRON_SWORD) == 0 && f.carried(PawnTicket.ITEM) == 1, "没收剑或没给票");
            test.assertTrue(f.stocked(Items.IRON_SWORD) == 0, "当的东西留在掌柜背囊里，第二天就清掉了");
            f.player.getInventory().add(copper(64));
            f.greet();
            f.press(ShopCounter.REDEEM);
            long cost = f.counter().cost(f.player.getUUID());
            test.assertTrue(cost == 120, "赎价不对：" + cost);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(carries(f, blade), "赎回来的不是原物");
            test.assertTrue(f.carried(cash()) == loan + 64 - cost && f.carried(PawnTicket.ITEM) == 0, "钱没扣对或票没收");
            test.assertTrue(pledges(f).isEmpty() && f.stocked(Items.IRON_SWORD) == 0, "赎完账上还有");
        }
        test.succeed();
    }

    /** 报了当价走开一趟：远处点了只说太远，走回来同一行照样当成；重新报过价的旧行、掌柜没了的行各说各的缘由。 */
    @GameTest(maxTicks = 100)
    public void steppingAwayKeepsTheQuote(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry();
            var blade = blade(f);
            f.player.getInventory().setItem(f.player.getInventory().getSelectedSlot(), blade.copy());
            f.press(ShopCounter.PAWN);
            var id = f.player.getUUID();
            var session = f.keeper.getStringUUID();
            var old = new ShopCounter.Selection(session, f.counter().step(id), ShopCounter.PAWN);
            f.press(ShopCounter.PAWN);
            test.assertTrue(says(f, old, "requoted"), "重新报过价，旧行没指向新行");
            var quoted = new ShopCounter.Selection(session, f.counter().step(id), ShopCounter.PLEDGE);
            var home = f.player.position();
            f.player.setPos(home.add(0, ShopCounter.WANDER * 2, 0));
            f.counter().tick(f.player);
            test.assertTrue(says(f, quoted, "far") && pledges(f).isEmpty(), "走远了点当下，没说太远");
            test.assertFalse(f.counter().talking(f.player, f.keeper), "人走开了，掌柜还当他正谈着");
            f.player.setPos(home);
            test.assertTrue(f.counter().choose(f.player, quoted).isEmpty() && pledges(f).size() == 1, "走回来同一行当不成");
            var last = new ShopCounter.Selection(session, f.counter().step(id), ShopCounter.LEAVE);
            f.keeper.discard();
            test.assertTrue(says(f, last, "gone"), "掌柜没了，没说他不在");
        }
        test.succeed();
    }

    private static boolean says(ShopFixture f, ShopCounter.Selection click, String suffix) {
        return f.counter().choose(f.player, click)
                .filter(line -> line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                        && text.getKey().equals(MerchantsMod.KEY + suffix)).isPresent();
    }

    @GameTest(maxTicks = 100)
    public void withoutTheMoneyNothingMoves(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry();
            pawn(f, blade(f));
            var ticket = f.player.getInventory();
            for (int slot = 0; slot < ticket.getContainerSize(); slot++) {
                if (ticket.getItem(slot).is(cash())) {
                    ticket.setItem(slot, ItemStack.EMPTY);
                }
            }
            f.greet();
            f.press(ShopCounter.REDEEM);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(f.keys().contains(PAWN + "short") && f.carried(PawnTicket.ITEM) == 1
                    && f.carried(Items.IRON_SWORD) == 0 && f.stocked(Items.IRON_SWORD) == 0 && pledges(f).size() == 1,
                    "钱不够却动了东西：" + f.keys());
            // 手里没拿东西、拿的不收当，都只说一句。
            f.carry(new ItemStack(Items.DIRT));
            f.greet();
            f.press(ShopCounter.PAWN);
            test.assertTrue(f.keys().contains(PAWN + "unwanted") && f.counter().loan(f.player.getUUID()) == 0, "泥巴也收当");
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void onlyAWellRegardedRegularRedeemsByFace(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, GOOD)) {
            f.carry();
            for (int time = 0; time < PawnRules.REGULAR; time++) {
                f.carry();
                // 票丢了，头两回掌柜还不认这张脸。
                f.greet();
                test.assertFalse(redeemable(f), "才当过 " + time + " 次就认脸");
                pawn(f, new ItemStack(Items.IRON_SWORD));
            }
            f.carry(copper(MONEY));
            f.morality(0);
            f.greet();
            test.assertFalse(redeemable(f), "品德平平也认脸");
            f.morality(GOOD);
            f.greet();
            long loan = pledges(f).getFirst().loan();
            f.press(ShopCounter.REDEEM);
            long cost = f.counter().cost(f.player.getUUID());
            test.assertTrue(cost == PawnRules.cost(loan, 20, false) && cost > PawnRules.cost(loan, 20, true), "没多收：" + cost);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(f.carried(Items.IRON_SWORD) == 1 && f.carried(cash()) == MONEY - cost
                    && pledges(f).size() == PawnRules.REGULAR - 1, "熟客没赎成");
        }
        test.succeed();
    }

    private static boolean redeemable(ShopFixture f) {
        return f.can(ShopCounter.REDEEM);
    }

    /** 邪派的当铺不做侠义之人的生意，可当在这儿的照样让赎。 */
    @GameTest(maxTicks = 100)
    public void aShopThatTurnsYouAwayStillHonoursTheTicket(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry();
            var blade = blade(f);
            pawn(f, blade);
            f.player.getInventory().add(copper(64));
            f.morality(SAINT);
            f.greet();
            test.assertTrue(f.keys().contains(PAWN + "honour"), "不认票：" + f.keys());
            test.assertTrue(f.visit().isEmpty() && !f.trading(), "不做生意还开界面");
            f.press(ShopCounter.REDEEM);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(carries(f, blade), "没赎回来");
        }
        test.succeed();
    }

    /** 正经当铺不招呼蒙面的客人，可票是真的就让赎；没票的，蒙着脸认不出是熟客。 */
    @GameTest(maxTicks = 100)
    public void aCoveredFaceRedeemsByTicketOnly(GameTestHelper test) {
        var real = ShopCounter.stranger;
        try (var f = new ShopFixture(test, UPRIGHT_PAWNER, GOOD)) {
            for (int time = 0; time < PawnRules.REGULAR; time++) {
                f.carry();
                pawn(f, new ItemStack(Items.IRON_SWORD));
            }
            var customer = f.player;
            customer.getInventory().add(copper(64));
            customer.getInventory().add(copper(64));
            ShopCounter.stranger = player -> player == customer;
            f.greet();
            test.assertTrue(f.keys().contains(MerchantsMod.KEY + "talk.covered") && f.keys().contains(PAWN + "honour"),
                    "蒙着脸拿票来，话不对：" + f.keys());
            test.assertTrue(f.counter().press(customer, ShopCounter.PAWN).isPresent(), "蒙着脸还收当");
            f.press(ShopCounter.REDEEM);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(f.carried(Items.IRON_SWORD) == 1 && f.carried(PawnTicket.ITEM) == 0, "蒙着脸凭票没赎成");
            f.carry(copper(64), copper(64), copper(64), copper(64));
            f.greet();
            test.assertFalse(redeemable(f), "蒙着脸还认得是熟客");
            ShopCounter.stranger = player -> false;
            f.greet();
            test.assertTrue(redeemable(f), "露出脸来，熟客却不让赎");
        } finally {
            ShopCounter.stranger = real;
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void unredeemedGoodsGoToTheShop(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            var ledger = PawnLedger.get(f.level);
            long now = f.level.getOverworldClockTime();
            var kept = ledger.take(shop(f), f.player.getUUID(), new ItemStack(Items.IRON_SWORD), 100, now);
            f.carry(PawnTicket.write(kept, 7, net.minecraft.network.chat.Component.empty()), copper(64), copper(64));
            f.greet();
            test.assertTrue(ledger.find(kept.id(), now).isPresent(), "当期最后一刻还没过就没了");
            // 掌柜死了：关门这几天不算在当期里；接手的人照样认票。
            TownShops.get(f.level).slain(f.level, f.keeper, Optional.empty());
            test.assertTrue(ledger.find(kept.id(), now + TownShops.VACANT).isPresent(), "关门的日子也算进当期了");
            test.assertTrue(ledger.find(kept.id(), now + TownShops.VACANT + 1).isEmpty(), "过了期还在账上");
        }
        test.succeed();
    }

    /** 掌柜死了换人，票在新掌柜那儿赎；另起一家同类的铺子不认。 */
    @GameTest(maxTicks = 100)
    public void theSuccessorTakesTheTicket(GameTestHelper test) {
        var f = new ShopFixture(test, PAWNER, 0);
        long clock = f.level.getOverworldClockTime();
        try {
            f.carry();
            var blade = blade(f);
            pawn(f, blade);
            f.player.getInventory().add(copper(64));
            var post = f.keeper.blockPosition();
            var shops = TownShops.get(f.level);
            shops.slain(f.level, f.keeper, Optional.empty());
            f.keeper.discard();
            var other = shops.seat(f.level, "gametest@" + UUID.randomUUID(), post, 0, f.kind).orElseThrow();
            f.face(other);
            test.assertTrue(f.can(ShopCounter.PAWN) && !f.can(ShopCounter.REDEEM), "别家也认这张票");
            other.discard();
            test.setTime(clock + TownShops.VACANT + 1);
            var next = shops.seat(f.level, f.settlement, post, 0, f.kind).orElseThrow();
            test.assertTrue(!next.getUUID().equals(f.keeper.getUUID()), "还是原来那位");
            f.face(next);
            f.press(ShopCounter.REDEEM);
            f.press(ShopCounter.RECLAIM);
            test.assertTrue(carries(f, blade), "接手的掌柜不认票");
            next.discard();
        } finally {
            test.setTime(clock);
            f.close();
        }
        test.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theLedgerSurvivesSaving(GameTestHelper test) {
        try (var f = new ShopFixture(test, PAWNER, 0)) {
            f.carry();
            var blade = blade(f);
            pawn(f, blade);
            var ops = f.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            var codec = PawnLedger.TYPE.codec();
            var saved = codec.encodeStart(ops, PawnLedger.get(f.level)).getOrThrow();
            var loaded = codec.parse(ops, saved).getOrThrow();
            var pledges = loaded.owned(shop(f), f.player.getUUID(), f.level.getOverworldClockTime());
            test.assertTrue(pledges.size() == 1 && ItemStack.matches(pledges.getFirst().goods(), blade)
                    && loaded.visits(shop(f), f.player.getUUID()) == 1, "存档读回来不一样：" + pledges);
        }
        test.succeed();
    }

    /** 不坐店的商人照货单卖货，价钱走同一套；死了不掉货。 */
    @GameTest(maxTicks = 100)
    public void aTravellingSellerTradesFromHisOwnPack(GameTestHelper test) {
        var f = new ShopFixture(test, PAWNER, 0);
            var seller = EntityTypes.VILLAGER.create(f.level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            seller.setNoAi(true);
            seller.setPos(f.player.position().add(1, 0, 0));
            f.level.addFreshEntity(seller);
            test.runAfterDelay(20, () -> {
                f.carry(copper(150));
                test.assertTrue(TravellingStalls.greet(f.player, seller, ROADSIDE), "不肯做生意");
                test.assertTrue(TravellingStalls.trading(f.player, seller), "界面没开");
                f.at(seller);
                f.buy(Items.BREAD);
                test.assertTrue(f.carried(Items.BREAD) == 1 && f.carried(cash()) == 50, "没买成：" + f.keys());
                TravellingStalls.close(f.player, seller);
                test.assertFalse(TravellingStalls.trading(f.player, seller), "走了还谈着");
                seller.discard();
                f.close();
                test.succeed();
            });
    }
}
