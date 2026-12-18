package dev.jiuqian.omni;

import java.math.BigInteger;

/** Limits are relative to the base node, never cumulative across a crafting chain. */
final class Policy {
    static final int MAX_DELAY=200, DIGITS=256;
    static final BigInteger AUTO_CREATIVE=BigInteger.TEN.pow(DIGITS).subtract(BigInteger.ONE);
    private static final BigInteger MAX_CALL=BigInteger.valueOf(Integer.MAX_VALUE);
    private static final int[] BASE={64,6400,10000,6400};

    static int base(int medium){
        if(medium<0||medium>=BASE.length)throw new IllegalArgumentException("medium");
        return BASE[medium];
    }

    static BigInteger capacity(int medium,Upgrade tier){
        return tier==Upgrade.CREATIVE?AUTO_CREATIVE:BigInteger.valueOf((long)BASE[medium]*tier.multiplier);
    }

    static BigInteger parse(String value){
        if(value.isEmpty()||value.length()>DIGITS||!value.chars().allMatch(c->c>='0'&&c<='9'))
            throw new NumberFormatException("Expected unsigned decimal capacity");
        return new BigInteger(value);
    }

    static BigInteger limit(int medium,Upgrade tier,BigInteger requested){
        BigInteger max=capacity(medium,tier);
        return requested.signum()==0?max:requested.min(max);
    }

    // Forge handler arguments are signed int. Only narrow a bounded slice, never the channel budget.
    static int slice(BigInteger budget){return budget.min(MAX_CALL).intValueExact();}
    static long nativeSlice(BigInteger budget){return budget.bitLength()>63?Long.MAX_VALUE:budget.longValueExact();}
    static boolean validResource(String name) {
        return name != null && name.length() <= 96 && name.matches("[a-zA-Z0-9_.:/-]+");
    }
}
