package dev.kizuna.meridian.merchants;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.GsonHelper;
import org.slf4j.LoggerFactory;

/**
 * 各类商人的登记表：开服和 {@code /reload} 时从数据包的 {@code merchant/} 目录读。
 * 一份登记写错只跳过那一份并记一行错误，不停服，也不拖垮别的商人；开发时由 GameTest 核 {@link #skipped} 拦下。
 */
public final class MerchantKinds {
    static final String DIRECTORY = "merchant";
    private static final String SUFFIX = ".json";
    private static volatile Map<Identifier, MerchantKind> kinds = Map.of();

    private static volatile Set<Identifier> skipped = Set.of();

    private MerchantKinds() { }

    static void load(MinecraftServer server) {
        var found = new LinkedHashMap<Identifier, MerchantKind>();
        var broke = new HashSet<Identifier>();
        var resources = server.getResourceManager().listResources(DIRECTORY, path -> path.getPath().endsWith(SUFFIX));
        resources.forEach((file, resource) -> {
            String path = file.getPath();
            var id = Identifier.fromNamespaceAndPath(file.getNamespace(),
                    path.substring(DIRECTORY.length() + 1, path.length() - SUFFIX.length()));
            try (Reader reader = resource.openAsReader()) {
                var json = GsonHelper.convertToJsonObject(JsonParser.parseReader(reader), "merchant");
                found.put(id, MerchantKind.parse(id, json, server.registryAccess()));
            } catch (IOException | RuntimeException broken) {
                broke.add(id);
                LoggerFactory.getLogger(MerchantsMod.MOD_ID).error("跳过写坏的商人登记 {}", file, broken);
            }
        });
        kinds = Map.copyOf(found);
        skipped = Set.copyOf(broke);
    }

    /** 上一次读登记时写坏、跳过了的那几份。 */
    static Set<Identifier> skipped() {
        return skipped;
    }

    public static Optional<MerchantKind> get(Identifier id) {
        return Optional.ofNullable(kinds.get(id));
    }

    /** 坐在这类聚落里的各类商人，按登记名排好，生成顺序每次一样。 */
    static List<MerchantKind> at(Identifier settlement) {
        return kinds.values().stream().filter(kind -> kind.settlement().equals(settlement))
                .sorted((a, b) -> a.id().compareTo(b.id())).toList();
    }

    static Map<Identifier, MerchantKind> all() {
        return kinds;
    }
}
