package dev.jiuqian.omni.integration.ae2s;

import ae2.api.config.Actionable;

import java.util.UUID;

/** Guard against a network storage provider synchronously routing back into another Omni endpoint. */
final class AeTransfer {
    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();
    private static final UUID UNKNOWN = new UUID(0, 0);

    private AeTransfer() {}

    static boolean sameOwner(UUID owner, UUID placedBy) {
        return owner != null && !UNKNOWN.equals(owner) && owner.equals(placedBy);
    }

    @FunctionalInterface
    interface Operation {
        long apply(int requested, Actionable mode);
    }

    static int run(int requested, boolean simulate, Operation operation) {
        if (requested <= 0 || ACTIVE.get() != null) return 0;
        ACTIVE.set(true);
        try {
            long moved = operation.apply(requested, simulate ? Actionable.SIMULATE : Actionable.MODULATE);
            if (moved < 0 || moved > requested) {
                throw new IllegalStateException("Invalid AE2S transfer result: " + moved + " of " + requested);
            }
            return (int) moved;
        } finally {
            ACTIVE.remove();
        }
    }
}
