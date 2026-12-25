package dev.kizuna.meridian.merchants;

/**
 * 铁匠磨刀的规矩（商人登记里的 {@code smith} 一节）和算账。纯数据、纯函数。
 *
 * @param whetPrice 磨一次的底价（文）
 * @param restore 磨一次补回最大耐久的百分之几；不像自己拿磨石那样越磨越少，但一样算一次
 * @param whetTicks 常人手脚磨一次在砧前要多久
 * @param reforgePrice 磨到再也磨不动的，回一次炉的底价（文）
 * @param reforgeTicks 回一次炉要多久
 */
public record SmithRules(int whetPrice, int restore, int whetTicks, int reforgePrice, int reforgeTicks) {
    private static final int PERCENT = 100;

    public SmithRules {
        if (whetPrice <= 0 || reforgePrice <= 0 || whetTicks <= 0 || reforgeTicks <= 0 || restore <= 0
                || restore > PERCENT) {
            throw new IllegalArgumentException("铁匠磨刀的价钱、时长或补回的比例不对");
        }
    }

    int price(boolean reforge) {
        return reforge ? reforgePrice : whetPrice;
    }

    int ticks(boolean reforge) {
        return reforge ? reforgeTicks : whetTicks;
    }

    /** 磨完还剩多少损耗：回炉的全好，磨的补回一份，至少一点。 */
    int damageAfter(boolean reforge, int damage, int maxDamage) {
        if (reforge) {
            return 0;
        }
        return Math.max(0, damage - Math.max(1, Math.round(maxDamage * restore / (float) PERCENT)));
    }
}
