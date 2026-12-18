package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.nio.charset.StandardCharsets;
import net.minecraft.entity.player.EntityPlayerMP;

final class Edit {
    public static boolean remote(EntityPlayerMP p, java.util.UUID id, java.util.function.BooleanSupplier gate) {
        Matrix m = Matrix.find(id);
        if (m == null || !m.permits(p,false) || gate == null || !gate.getAsBoolean()) return false;
        MatrixEdit.show(p,m,0,gate);
        return true;
    }
    static void put(ByteBuf b, String text, int max) {
        String s = text.substring(0, Math.min(max, text.length()));
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        b.writeShort(bytes.length).writeBytes(bytes);
    }

    static String get(ByteBuf b, int max) {
        int count = b.readUnsignedShort();
        if (count > max * 4 || count > b.readableBytes()) throw new IllegalArgumentException("Bad text");
        String s = b.readCharSequence(count, StandardCharsets.UTF_8).toString();
        if (s.length() > max) throw new IllegalArgumentException("Bad length");
        return s;
    }
}
