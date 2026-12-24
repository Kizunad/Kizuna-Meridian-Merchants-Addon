package dev.kizuna.meridian.merchants;

/** 当铺的算账：当多少、赎多少、谁算熟客。纯函数。 */
final class PawnRules {
    /** 在这家当过这么多次才算熟客（orch 12-23）。 */
    static final int REGULAR = 3;
    private static final int PERCENT = 100;
    /** 凭熟脸赎的多收一成。 */
    private static final int FACE_PERCENT = 110;
    /** 再破的东西也按这么多成算。 */
    private static final double WORST = 0.25;

    private PawnRules() { }

    /** 估价：底价按还剩多少耐久折，至少一文。 */
    static int worth(int price, int damage, int maxDamage) {
        double left = maxDamage <= 0 ? 1 : 1 - (double) damage / maxDamage;
        return (int) Math.max(1, Math.round(price * Math.max(WORST, left)));
    }

    /** 赎回要几文：本钱加利钱，不凭票的再多收一成；不足一文的进上去。 */
    static long cost(long loan, int interestPercent, boolean ticketed) {
        long cost = ceil(loan * (PERCENT + interestPercent));
        return ticketed ? cost : ceil(cost * FACE_PERCENT);
    }

    private static long ceil(long hundredths) {
        return Math.ceilDiv(hundredths, (long) PERCENT);
    }

    /** 掌柜认不认这张脸：品德好，又是常来的。 */
    static boolean regular(boolean goodName, int visits) {
        return goodName && visits >= REGULAR;
    }
}
