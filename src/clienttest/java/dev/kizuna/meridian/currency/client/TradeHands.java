package dev.kizuna.meridian.currency.client;

import dev.kizuna.inventoryui.client.ClientModule;
import dev.kizuna.meridian.currency.TradeCounter;
import dev.kizuna.meridian.currency.TradeWire;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.lwjgl.glfw.GLFW;

/** 替客人的手：对着掌柜按右键，在交易窗里点货、点按钮。和窗口同包，好读实际画出来的点击区域。 */
public final class TradeHands {
    private static final int HALF = 2;
    private final ClientGameTestContext ctx;
    private final TradeModule module;

    public TradeHands(ClientGameTestContext ctx) {
        this.ctx = ctx;
        module = FabricLoader.getInstance().getEntrypoints("kizuna_inventory_ui", ClientModule.class).stream()
                .filter(TradeModule.class::isInstance).map(TradeModule.class::cast).findFirst().orElseThrow();
    }

    /** 看着这个人按一下右键（真的鼠标键）。他会转身挪步，所以每刻重新对准，直到准星落在他身上。 */
    public void use(UUID actor) {
        ctx.waitFor(client -> client.gui.screen() == null && client.level.getEntity(actor) != null);
        try {
            ctx.waitFor(client -> {
                if (client.hitResult instanceof EntityHitResult hit && hit.getEntity().getUUID().equals(actor)) {
                    return true;
                }
                client.player.lookAt(EntityAnchorArgument.Anchor.EYES, client.level.getEntity(actor).getEyePosition());
                return false;
            });
        } catch (AssertionError missed) {
            throw new AssertionError(ctx.computeOnClient(client -> aim(client, actor)), missed);
        }
        ctx.getInput().pressMouse(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
    }

    /** 准星没落到人身上时，说清两边各站在哪、准星落在了什么上。 */
    private static String aim(Minecraft client, UUID actor) {
        var target = client.level.getEntity(actor);
        var hit = client.hitResult;
        String on = hit instanceof EntityHitResult other ? other.getEntity().toString()
                : hit instanceof BlockHitResult block ? block.getType() + " " + client.level.getBlockState(block.getBlockPos())
                        + " " + block.getBlockPos().toShortString() : "空";
        return "准星没落在人身上：客人 " + client.player.position() + "，对方 "
                + (target == null ? "不见了" : target.position()) + "，准星落在 " + on;
    }

    public boolean open() {
        return ctx.computeOnClient(client -> module.view != null);
    }

    /** 等窗开了、当前选中的那一行有了回话（报价或者提示）。 */
    public void settle() {
        ctx.waitFor(client -> module.view != null && (module.view.session.rows().isEmpty()
                || module.view.session.bill != null || !module.view.session.notice.getString().isEmpty()));
    }

    public List<TradeWire.Row> rows() {
        return ctx.computeOnClient(client -> List.copyOf(module.view.session.rows()));
    }

    public boolean quoted() {
        return ctx.computeOnClient(client -> module.view.session.bill != null);
    }

    /** 点中第一行合意的货；不在眼前就往下滚。 */
    public void pick(Predicate<TradeWire.Row> wanted) {
        var row = rows().stream().filter(wanted).findFirst().orElseThrow(() -> new AssertionError("货单里没有要的货"));
        String key = row.id().toString();
        for (int step = 0; step < rows().size() && !drawn(key); step++) {
            ctx.runOnClient(client -> {
                var shown = module.view.session.rows().stream().map(line -> line.id().toString()).filter(this::drawnNow)
                        .findFirst().orElseThrow();
                var box = module.view.target(shown).rect();
                module.view.onMouseScroll(box.x() + 1 - module.view.x(), box.y() + 1 - module.view.y(), -1);
            });
            ctx.waitTick();
        }
        click(key);
        settle();
    }

    private boolean drawn(String key) {
        return ctx.computeOnClient(client -> drawnNow(key));
    }

    private boolean drawnNow(String key) {
        try {
            module.view.target(key);
            return true;
        } catch (java.util.NoSuchElementException hidden) {
            return false;
        }
    }

    /** 鼠标点在控件正中，走屏幕事件。 */
    public void click(String key) {
        ctx.waitTick();
        ctx.runOnClient(client -> {
            var box = module.view.target(key).rect();
            var event = new MouseButtonEvent(box.x() + box.width() / HALF, box.y() + box.height() / HALF,
                    new MouseButtonInfo(GLFW.GLFW_MOUSE_BUTTON_LEFT, 0));
            var screen = client.gui.screen();
            screen.mouseClicked(event, false /* doubleClick */);
            screen.mouseReleased(event);
        });
    }

    /** 点购买或出售，等到「成交」。 */
    public void deal(String button) {
        click(button);
        ctx.waitFor(client -> module.view.session.notice.equals(TradeCounter.label("done")));
    }

    public void expect(String notice) {
        ctx.waitFor(client -> module.view.session.notice.equals(TradeCounter.label(notice)));
    }

    /** 点窗口上方的按钮：窗和工作台都该关掉。 */
    public void serve(String service) {
        click(service);
        ctx.waitFor(client -> module.view == null && client.gui.screen() == null);
    }

    public void close() {
        ctx.runOnClient(client -> client.gui.screen().onClose());
        ctx.waitFor(client -> module.view == null && client.gui.screen() == null);
    }
}
