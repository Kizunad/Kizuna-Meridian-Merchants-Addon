package dev.kizuna.meridian.merchants.api;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.merchants.MerchantsMod;
import dev.kizuna.meridian.merchants.OrderLedger;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.LoggerFactory;

/**
 * 请铁匠定打：哪位铁匠接哪几样，收料、记账、取货。开服和 {@code /reload} 时从数据包读登记；
 * 一份写错只跳过那一份并记日志。钱由柜台另收，这里不碰。只在服务端主线程调。
 */
public final class SmithOrders {
    private static final String DIRECTORY = "smith_order";
    private static final String SUFFIX = ".json";
    private static volatile List<SmithOrder> orders = List.of();

    /** 一张定打单说定了：定钱付了、料交了，条子也给了。 */
    public static final Event<Commissioned> COMMISSIONED = EventFactory.createArrayBacked(Commissioned.class,
            listeners -> (player, keeper, order, placed) -> {
                for (var listener : listeners) {
                    listener.commissioned(player, keeper, order, placed);
                }
            });

    private SmithOrders() { }

    /** 听定打单的：谁、在哪位铁匠那里、定的哪一样、账上的哪一单。 */
    @FunctionalInterface
    public interface Commissioned {
        void commissioned(ServerPlayer player, Mob keeper, SmithOrder order, Placed placed);
    }

    /** 账上的一单。 */
    public record Placed(UUID id, String shop, UUID owner, ItemStack goods, long balance, long ready) {
        public boolean done(long now) {
            return ready <= now;
        }
    }

    public static void load(MinecraftServer server) {
        var found = new ArrayList<SmithOrder>();
        var ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
        server.getResourceManager().listResources(DIRECTORY, path -> path.getPath().endsWith(SUFFIX))
                .forEach((file, resource) -> {
                    String path = file.getPath();
                    var id = Identifier.fromNamespaceAndPath(file.getNamespace(),
                            path.substring(DIRECTORY.length() + 1, path.length() - SUFFIX.length()));
                    try (Reader reader = resource.openAsReader()) {
                        found.add(checked(SmithOrder.codec(id).parse(ops, JsonParser.parseReader(reader)).getOrThrow()));
                    } catch (IOException | RuntimeException broken) {
                        LoggerFactory.getLogger(MerchantsMod.MOD_ID).error("跳过写坏的定打登记 {}", file, broken);
                    }
                });
        found.sort(Comparator.comparing(SmithOrder::id));
        orders = List.copyOf(found);
    }

    /** 铜钱银两不能当料：结账会把料一起花掉，也会找零多出料来。 */
    private static SmithOrder checked(SmithOrder order) {
        for (var coin : CurrencyMod.catalog().denominations()) {
            if (order.materials().stream().anyMatch(material ->
                    BuiltInRegistries.ITEM.getKey(material.item()).equals(coin.item()))) {
                throw new IllegalArgumentException("定打 " + order.id() + " 拿钱当料：" + coin.item());
            }
        }
        return order;
    }

    /** 这位铁匠接的，按登记名排，每次次序一样。 */
    public static List<SmithOrder> at(Identifier smith) {
        return orders.stream().filter(order -> order.smiths().contains(smith)).toList();
    }

    /** 主世界的时辰：睡一觉也算过了一夜。工期按它算。 */
    public static long now(ServerLevel level) {
        return level.getOverworldClockTime();
    }

    /** 他身上还缺哪样料；不缺为空。 */
    public static Optional<SmithOrder.Material> missing(ServerPlayer player, SmithOrder order) {
        return order.materials().stream().filter(material -> carried(player, material) < material.count()).findFirst();
    }

    private static int carried(ServerPlayer player, SmithOrder.Material material) {
        int total = 0;
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = player.getInventory().getItem(slot);
            total += stack.is(material.item()) ? stack.getCount() : 0;
        }
        return total;
    }

    /**
     * 下定：从他身上收走料，记进账里。料不够就什么都不动、返回空。
     *
     * @param balance 取货时还要付几文
     */
    public static Optional<Placed> place(ServerPlayer player, String shop, SmithOrder order, long balance) {
        if (missing(player, order).isPresent()) {
            return Optional.empty();
        }
        for (var material : order.materials()) {
            int left = material.count();
            for (int slot = 0; slot < Inventory.INVENTORY_SIZE && left > 0; slot++) {
                var stack = player.getInventory().getItem(slot);
                if (stack.is(material.item())) {
                    int taken = Math.min(left, stack.getCount());
                    player.getInventory().removeItem(slot, taken);
                    left -= taken;
                }
            }
        }
        long ready = now(player.level()) + (long) order.days() * OrderLedger.DAY;
        return Optional.of(OrderLedger.get(player.level()).take(shop, player.getUUID(), order.result(), balance, ready));
    }

    /** 他在这家的单子，先好的在前。 */
    public static List<Placed> owned(ServerPlayer player, String shop) {
        return OrderLedger.get(player.level()).owned(shop, player.getUUID());
    }

    /** 取走一单：到了日子才给，从账上划掉，东西交到他手上（包满了掉在脚边）。 */
    public static boolean fetch(ServerPlayer player, UUID id) {
        var ledger = OrderLedger.get(player.level());
        var placed = ledger.find(id).filter(order -> order.done(now(player.level())));
        placed.ifPresent(order -> {
            ledger.close(id);
            player.getInventory().placeItemBackInInventory(order.goods().copy());
        });
        return placed.isPresent();
    }
}
