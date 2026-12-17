package dev.jiuqian.omni;

import java.util.UUID;
import java.util.regex.Pattern;

/** Decisions made by the server. Only a non-blank valid name can activate a route. */
final class Policy {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_.-]{1,24}");

    static boolean valid(String name) { return name != null && NAME.matcher(name).matches(); }

    static boolean linked(UUID a, UUID b, String from, String to, boolean sameWorld,
                          boolean fromAcross, boolean toAcross) {
        return a != null && a.equals(b) && valid(from) && from.equals(to)
                && (sameWorld || (fromAcross && toAcross));
    }

    static int cap(int chips) { return 4 << Math.max(0, Math.min(4, chips)); }
}
