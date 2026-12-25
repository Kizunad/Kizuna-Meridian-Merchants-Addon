package dev.kizuna.meridian.merchants;

import dev.kizuna.meridian.story.fabric.StorySkins;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.Identifier;

/**
 * 接替的新掌柜穿什么：一家店一张自己的皮肤，ID 是「商人登记名_successor」。
 * 别的附属的店照同样的名字用 {@link StorySkins#register} 登记就会穿上；没登记的，从剧情的群演脸里挑。
 */
final class Successors {
    private static final String SUFFIX = "_successor";
    private static final List<String> OWN = List.of("apothecary", "bookseller", "weaponsmith");

    private Successors() { }

    static void register() {
        for (String shop : OWN) {
            var kind = Identifier.fromNamespaceAndPath("meridian_merchants", shop);
            StorySkins.register(id(kind), kind.withPath("textures/entity/npc/" + shop + SUFFIX + ".png"));
        }
    }

    static Optional<String> skin(MerchantKind kind) {
        return Optional.of(id(kind.id())).filter(StorySkins::known);
    }

    private static String id(Identifier kind) {
        return kind + SUFFIX;
    }
}
