package dev.kizuna.meridian.merchants;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.story.server.MerchantStanding.Tone;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.Mob;

/**
 * 讲价：一件货一天讲一次，成不成看掌柜当天的心情和他待你的那一档。
 * 心情和谁讲过什么都存在掌柜身上，隔天作废重来。
 */
record Haggling(long day, Mood mood, Map<String, Outcome> done) {
    enum Mood implements StringRepresentable {
        GOOD("good"), EVEN("even"), SOUR("sour");

        static final Codec<Mood> CODEC = StringRepresentable.fromEnum(Mood::values);
        private final String key;

        Mood(String key) {
            this.key = key;
        }

        @Override
        public String getSerializedName() {
            return key;
        }
    }

    /** 成了、照原价、讲崩了（这件当天不卖他）。 */
    enum Outcome implements StringRepresentable {
        WON("won"), HELD("held"), BLOWN("blown");

        static final Codec<Outcome> CODEC = StringRepresentable.fromEnum(Outcome::values);
        private final String key;

        Outcome(String key) {
            this.key = key;
        }

        @Override
        public String getSerializedName() {
            return key;
        }
    }

    static final Codec<Haggling> CODEC = RecordCodecBuilder.create(b -> b.group(
            Codec.LONG.fieldOf("day").forGetter(Haggling::day),
            Mood.CODEC.fieldOf("mood").forGetter(Haggling::mood),
            Codec.unboundedMap(Codec.STRING, Outcome.CODEC).fieldOf("done").forGetter(Haggling::done)
    ).apply(b, Haggling::new));
    static final AttachmentType<Haggling> TODAY = AttachmentRegistry.<Haggling>builder().persistent(CODEC)
            .buildAndRegister(Identifier.fromNamespaceAndPath(MerchantsMod.MOD_ID, "haggling"));

    /** 每种话备几句。 */
    static final int LINES = 3;
    private static final int PERCENT = 100;
    /** 十天里大约三天心情好、三天心情差。 */
    private static final int GOOD_SHARE = 30;
    private static final int SOUR_SHARE = 30;
    /** 心情平常、待你也平常时，一半能成。 */
    private static final int EVEN_CHANCE = 50;
    /** 讲成了收九成。 */
    private static final int WON_PERCENT = 90;

    Haggling {
        done = Map.copyOf(done);
    }

    /** 随模组初始化把存档类型登记好。 */
    static void register() { }

    /** 他今天的心情和今天讲过的价；头一回问时定下来，记在他身上。 */
    static Haggling today(Mob keeper, long day) {
        var known = keeper.getAttached(TODAY);
        if (known != null && known.day() == day) {
            return known;
        }
        int roll = roll(keeper.getUUID() + "/" + day);
        var mood = roll < GOOD_SHARE ? Mood.GOOD : roll < GOOD_SHARE + SOUR_SHARE ? Mood.SOUR : Mood.EVEN;
        var fresh = new Haggling(day, mood, Map.of());
        keeper.setAttached(TODAY, fresh);
        return fresh;
    }

    private static int roll(String seed) {
        return new Random(UUID.nameUUIDFromBytes(seed.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .getMostSignificantBits()).nextInt(PERCENT);
    }

    private static String key(UUID player, int ware) {
        return player + "/" + ware;
    }

    Optional<Outcome> outcome(UUID player, int ware) {
        return Optional.ofNullable(done.get(key(player, ware)));
    }

    /** 讲一次；讲过的还是原来那个结果。 */
    static Outcome ask(Mob keeper, long day, UUID player, int ware, Tone tone) {
        var today = today(keeper, day);
        var before = today.outcome(player, ware);
        if (before.isPresent()) {
            return before.get();
        }
        String key = key(player, ware);
        var outcome = settle(today.mood(), tone, roll(keeper.getUUID() + "/" + day + "/" + key));
        var all = new HashMap<>(today.done());
        all.put(key, outcome);
        keeper.setAttached(TODAY, new Haggling(day, today.mood(), all));
        return outcome;
    }

    /** 心情好一定成；心情差硬讲就崩，只有最亲近的那一档不翻脸；平常日子看他待你如何。 */
    static Outcome settle(Mood mood, Tone tone, int roll) {
        return switch (mood) {
            case GOOD -> Outcome.WON;
            case SOUR -> tone == Tone.KINDRED ? Outcome.HELD : Outcome.BLOWN;
            case EVEN -> switch (tone) {
                case KINDRED, WARM -> Outcome.WON;
                case PLAIN -> roll < EVEN_CHANCE ? Outcome.WON : Outcome.HELD;
                case WARY, REFUSE -> Outcome.HELD;
            };
        };
    }

    /** 讲成以后的价：九成，至少便宜一文；一文的东西没得讲。 */
    static long cut(long ask) {
        return Math.max(1, Math.min(ask - 1, ask * WON_PERCENT / PERCENT));
    }

    /** 从他那类铺子的一组话里挑一句；同一位掌柜同一天总是同一句。 */
    static Component line(MerchantKind kind, String topic, String group, Mob keeper, long day) {
        int line = 1 + Math.floorMod((keeper.getUUID() + "/" + day + "/" + topic + "." + group).hashCode(), LINES);
        return Component.translatable(MerchantsMod.KEY + topic + "." + kind.patter().key + "." + group + "." + line);
    }
}
