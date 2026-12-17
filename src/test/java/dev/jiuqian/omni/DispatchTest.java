package dev.jiuqian.omni;

import java.util.UUID;

public final class DispatchTest {
    private static int checks;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("check " + checks);
        checks++;
    }

    private static final class Mock implements Dispatch.Port<Integer> {
        int source = 64, held, delivered, room, accepted, takes;
        boolean match = true;
        @Override public Integer peek(int max) { return Math.min(source, max); }
        @Override public int space(Integer parcel, int limit) { return Math.min(room, limit); }
        @Override public Integer take(int n) { takes++; source -= n; return n; }
        @Override public Integer send(Integer n) {
            check(held == n);
            int amount = Math.min(n, accepted);
            delivered += amount;
            return n - amount;
        }
        @Override public boolean matches(Integer a, Integer b) { return match; }
        @Override public int count(Integer n) { return n; }
        @Override public void retain(Integer n) { held = n; }
    }

    public static void main(String[] args) {
        UUID a = new UUID(1, 2), b = new UUID(1, 3);
        check(!Policy.valid(null));
        check(!Policy.valid(""));
        check(Policy.valid("a.b-c_0"));
        check(Policy.valid("r".repeat(24)));
        check(!Policy.valid("r".repeat(25)));
        check(!Policy.valid("a b"));
        check(!Policy.linked(null, null, "f", "f", true, true, true));
        check(!Policy.linked(a, b, "f", "f", true, true, true));
        check(!Policy.linked(a, a, "f", "x", true, true, true));
        for (int flags = 0; flags < 8; flags++) {
            check(Policy.linked(a, a, "net", "net", (flags & 1) != 0,
                    (flags & 2) != 0, (flags & 4) != 0) == ((flags & 1) != 0 || (flags & 6) == 6));
        }
        check(Policy.cap(-1) == 4 && Policy.cap(5) == 64);
        int cases = 0;
        for (int tier = 0; tier <= 4; tier++) {
            int limit = Policy.cap(tier);
            check(limit == (4 << tier));
            for (int room = 0; room <= 64; room++) for (int accepted = 0; accepted <= 64; accepted++) {
                Mock m = new Mock();
                m.room = room;
                m.accepted = accepted;
                int moved = Dispatch.once(m, 0, limit);
                int taken = Math.min(limit, room);
                check(moved == Math.min(taken, accepted));
                check(m.source == 64 - taken && m.held == taken - moved && m.delivered == moved);
                check(m.takes == (room == 0 ? 0 : 1));
                if (m.held != 0) {
                    int before = m.held;
                    m.room = 0;
                    check(Dispatch.once(m, m.held, limit) == 0 && m.held == before);
                    m.room = m.accepted = 64;
                    check(Dispatch.once(m, m.held, limit) == before);
                    check(m.source + m.delivered == 64 && m.takes == 1 && m.held == 0);
                }
                cases++;
            }
        }
        Mock changed = new Mock();
        changed.match = false;
        changed.room = changed.accepted = 32;
        check(Dispatch.once(changed, 0, 32) == 0);
        check(changed.held == 32 && changed.source == 32 && changed.delivered == 0);
        System.out.println("Dispatch + policy: " + cases + " acceptance combinations, " + checks + " assertions");
    }
}
