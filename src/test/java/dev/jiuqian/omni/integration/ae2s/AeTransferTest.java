package dev.jiuqian.omni.integration.ae2s;

import ae2.api.config.Actionable;

import java.util.UUID;

/** Run with AE2 Supergiant 1.2.0 on the test classpath; no world or Forge bootstrap. */
public final class AeTransferTest {
    private static int checks;

    private static void check(boolean condition) {
        ++checks;
        if (!condition) throw new AssertionError("check " + checks);
    }

    private static void invalid(long result) {
        try {
            AeTransfer.run(8, false, (requested, mode) -> result);
            throw new AssertionError("invalid count accepted: " + result);
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("Invalid AE2S transfer"));
        }
    }

    public static void main(String[] args) {
        UUID owner = new UUID(5, 2);
        check(AeTransfer.sameOwner(owner, new UUID(5, 2)));
        check(!AeTransfer.sameOwner(owner, new UUID(5, 3)));
        check(!AeTransfer.sameOwner(owner, null));
        check(!AeTransfer.sameOwner(null, null));
        check(!AeTransfer.sameOwner(new UUID(0, 0), new UUID(0, 0)));

        AeTransfer.Operation forbidden = (n, mode) -> { throw new AssertionError("unexpected call"); };
        check(AeTransfer.run(0, false, forbidden) == 0);
        check(AeTransfer.run(-9, true, forbidden) == 0);
        int[] stock = {12};
        int offered = AeTransfer.run(9, true, (n, mode) -> {
            check(mode == Actionable.SIMULATE && n == 9);
            return Math.min(n, stock[0]);
        });
        check(offered == 9 && stock[0] == 12);
        stock[0] = 4; // Other consumers may have withdrawn in between.
        int moved = AeTransfer.run(offered, false, (n, mode) -> {
            check(mode == Actionable.MODULATE && n == 9);
            check(AeTransfer.run(8, true, forbidden) == 0);
            check(AeTransfer.run(8, false, forbidden) == 0);
            int accepted = Math.min(n, stock[0]);
            stock[0] -= accepted;
            return accepted;
        });
        check(moved == 4 && stock[0] == 0);
        check(AeTransfer.run(7, false, (n, mode) -> 0) == 0);
        invalid(-1);
        invalid(9);
        invalid(Long.MAX_VALUE);
        RuntimeException failure = new RuntimeException("write status unknown");
        try {
            AeTransfer.run(4, false, (n, mode) -> { throw failure; });
            throw new AssertionError("failure hidden");
        } catch (RuntimeException propagated) {
            check(propagated == failure);
        }
        check(AeTransfer.run(Integer.MAX_VALUE, false, (n, mode) -> n) == Integer.MAX_VALUE);
        System.out.println("AE2S transfer guard: " + checks + " checks passed");
        NativePowerProbe.main(args);
    }
}
