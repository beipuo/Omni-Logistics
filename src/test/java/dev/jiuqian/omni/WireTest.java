package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public final class WireTest {
    public static void main(String[] args) {
        ByteBuf b = Unpooled.buffer();
        try {
            Edit.Snapshot s = new Edit.Snapshot();
            s.token = 1298471L; s.where = -74002L;
            s.channel = "tomato_5";
            s.label = "番茄";
            s.chips = 4; s.boost = -1; s.filter = 2; s.pending = 64;
            s.side = 5; s.across = true; s.source = true; s.fault = true;
            s.toBytes(b);
            Edit.Snapshot r = new Edit.Snapshot();
            r.fromBytes(b);
            assert b.readableBytes() == 0;
            assert r.token == s.token && r.where == s.where && r.label.equals(s.label);
            assert r.channel.equals(s.channel) && r.boost == -1 && r.filter == 2;
            assert r.chips == 4 && r.pending == 64 && r.side == 5;
            assert r.across && r.source && r.fault && !r.ae;
            b.clear().writeShort(65535);
            try {
                Edit.get(b, 24);
                throw new AssertionError("Oversized channel");
            } catch (IllegalArgumentException expected) {}
            b.clear().writeShort(10).writeByte(1);
            try {
                Edit.get(b, 24);
                throw new AssertionError("Truncated channel");
            } catch (IllegalArgumentException expected) {}
            System.out.println("Netty: private snapshot, oversized & truncated text passed");
        } finally { b.release(); }
    }
}
