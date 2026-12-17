package dev.jiuqian.omni;

import java.io.*;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.*;

final class GhostData {
    static final int LIMIT = 24576; // envelope for two independently bounded banks plus settings
    static byte[] encode(NBTTagCompound tag) {
        if (tag == null || tag.isEmpty()) return new byte[0];
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            CompressedStreamTools.write(tag,out);
            if (bytes.size() > LIMIT) throw new IllegalArgumentException("Ghost data too large");
            return bytes.toByteArray();
        } catch (IOException ex) { throw new IllegalArgumentException("Ghost data", ex); }
    }
    static void write(ByteBuf buf, byte[] data) {
        if (data.length > LIMIT) throw new IllegalArgumentException("Ghost data too large");
        buf.writeShort(data.length).writeBytes(data);
    }
    static byte[] read(ByteBuf buf) {
        int len = buf.readUnsignedShort();
        if (len > LIMIT || len > buf.readableBytes()) throw new IllegalArgumentException("Ghost data length");
        byte[] bytes = new byte[len];
        buf.readBytes(bytes);
        return bytes;
    }
    static NBTTagCompound decode(byte[] data) {
        if (data.length == 0) return new NBTTagCompound();
        if (data.length > LIMIT) throw new IllegalArgumentException("Ghost data too large");
        try (DataInputStream check = new DataInputStream(new ByteArrayInputStream(data))) {
            if (check.readUnsignedByte() != 10) throw new IOException("Expected compound");
            check.readUTF();
            scan(check,10,1,new int[]{1200});
            if (check.available() != 0) throw new IOException("Trailing ghost data");
        } catch (IOException ex) { throw new IllegalArgumentException("Ghost data shape",ex); }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            NBTTagCompound tag = CompressedStreamTools.read(in,new NBTSizeTracker(131072));
            if (in.available() != 0) throw new IllegalArgumentException("Trailing ghost data");
            return tag;
        } catch (IOException ex) { throw new IllegalArgumentException("Ghost data", ex); }
    }

    /** Reject impossible announced lengths without calling Minecraft's array allocators. */
    private static void scan(DataInputStream in,int type,int depth,int[] remaining) throws IOException {
        if (--remaining[0] < 0 || depth > 20) throw new IOException("Ghost data complexity");
        switch (type) {
            case 1 -> in.skipNBytes(1);
            case 2 -> in.skipNBytes(2);
            case 3, 5 -> in.skipNBytes(4);
            case 4, 6 -> in.skipNBytes(8);
            case 7, 11, 12 -> {
                int count = in.readInt();
                int width = type == 7 ? 1 : type == 11 ? 4 : 8;
                if (count < 0 || count > in.available()/width) throw new IOException("Ghost array length");
                in.skipNBytes((long) count * width);
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int child = in.readUnsignedByte();
                int count = in.readInt();
                if (count < 0 || count > remaining[0] || child > 12 || (child == 0 && count > 0))
                    throw new IOException("Ghost list length");
                for (int i = 0; i < count; i++) scan(in,child,depth+1,remaining);
            }
            case 10 -> {
                int child;
                while ((child = in.readUnsignedByte()) != 0) {
                    in.readUTF();
                    scan(in,child,depth+1,remaining);
                }
            }
            default -> throw new IOException("Ghost tag type");
        }
    }
}
