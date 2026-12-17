package dev.jiuqian.omni;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/** Bound a materialized ghost before deep copying. Wire length is checked separately before decoding. */
final class GhostNbt {
    static final int MAX_BYTES = 8192;
    private GhostNbt() {}

    static void check(NBTTagCompound tag) {
        check(tag, MAX_BYTES, 16, 512);
    }

    static void checkBank(NBTTagCompound tag) {
        // Leave room for the containing lane's fixed configuration fields.
        check(tag, MAX_BYTES - 256, 15, 496);
    }

    private static void check(NBTTagCompound tag, int bytes, int depth, int nodes) {
        if (tag == null) return;
        visit(tag, 1, depth, nodes);

        try {
            CompressedStreamTools.write(tag, new DataOutputStream(new Limit(bytes)));
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid ghost NBT", ex);
        }
    }

    private static int visit(NBTBase tag, int depth, int limit, int remaining) {
        if (tag == null || depth > limit || --remaining < 0) {
            throw new IllegalArgumentException("Ghost NBT too complex");
        }
        if (tag instanceof NBTTagCompound compound) {
            for (String name : compound.getKeySet()) {
                remaining = visit(compound.getTag(name), depth + 1, limit, remaining);
            }
        } else if (tag instanceof NBTTagList list) {
            for (int i = 0; i < list.tagCount(); i++) {
                remaining = visit(list.get(i), depth + 1, limit, remaining);
            }
        }
        return remaining;
    }

    private static final class Limit extends OutputStream {
        private int left;
        private Limit(int limit) { left = limit; }
        @Override public void write(int b) throws IOException { spend(1); }
        @Override public void write(byte[] bytes, int start, int count) throws IOException { spend(count); }
        private void spend(int count) throws IOException {
            if (count > left) throw new IOException("Ghost NBT exceeds byte limit");
            left -= count;
        }
    }
}
