package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.network.simpleimpl.*;

/** Snapshots are private to the wrench holder. No item NBT or client-supplied owner on the wire. */
public final class Edit {
    static void show(EntityPlayerMP p, Relay r) {
        r.token = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        r.expires = r.getWorld().getTotalWorldTime() + 1200;
        Snapshot m = new Snapshot();
        m.where = r.getPos().toLong();
        m.token = r.token;
        m.channel = r.channel;
        m.source = r.source;
        m.across = r.across;
        m.ae = r.ae;
        m.side = r.face.getIndex();
        m.chips = r.chips;
        m.pending = r.pending.getCount();
        m.fault = r.fault;
        m.label = r.sample.isEmpty() ? "" : r.sample.getDisplayName();
        Omni.wire.sendTo(m, p);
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

    public static class Request implements IMessage {
        long where, token;
        int side, filter, boost;
        boolean source, across, ae;
        String channel;
        @Override public void fromBytes(ByteBuf b) {
            where = b.readLong();
            token = b.readLong();
            side = b.readUnsignedByte();
            filter = b.readUnsignedByte();
            boost = b.readByte();
            source = b.readBoolean();
            across = b.readBoolean();
            ae = b.readBoolean();
            channel = get(b, 24);
        }
        @Override public void toBytes(ByteBuf b) {
            b.writeLong(where).writeLong(token).writeByte(side).writeByte(filter).writeByte(boost);
            b.writeBoolean(source).writeBoolean(across).writeBoolean(ae);
            put(b, channel, 24);
        }
    }

    public static final class Snapshot extends Request {
        int chips, pending;
        boolean fault;
        String label;
        @Override public void fromBytes(ByteBuf b) {
            super.fromBytes(b);
            chips = b.readUnsignedByte();
            pending = b.readUnsignedByte();
            fault = b.readBoolean();
            label = get(b, 60);
        }
        @Override public void toBytes(ByteBuf b) {
            super.toBytes(b);
            b.writeByte(chips).writeByte(pending).writeBoolean(fault);
            put(b, label, 60);
        }
    }

    public static final class Show implements IMessageHandler<Snapshot, IMessage> {
        @Override public IMessage onMessage(Snapshot m, MessageContext ctx) {
            Panel.open(m);
            return null;
        }
    }

    public static final class Apply implements IMessageHandler<Request, IMessage> {
        @Override public IMessage onMessage(Request m, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (!apply(player, m)) player.sendStatusMessage(new TextComponentTranslation("omni.rejected"), true);
            });
            return null;
        }

        private boolean apply(EntityPlayerMP p, Request m) {
            if (p.getHeldItemMainhand().getItem() != Omni.wrench || m.side > 5
                    || m.filter > 2 || Math.abs(m.boost) > 1
                    || (!m.channel.isEmpty() && !Policy.valid(m.channel))) return false;
            WorldServer world = p.getServerWorld();
            BlockPos pos = BlockPos.fromLong(m.where);
            if (pos.getY() < 0 || pos.getY() > 255 || !world.isBlockLoaded(pos)
                    || !(world.getTileEntity(pos) instanceof Relay r)
                    || !r.mayEdit(p) || r.fault || m.token <= 0 || r.token != m.token
                    || world.getTotalWorldTime() > r.expires) return false;
            r.token = 0;
            if (!r.pending.isEmpty() || r.chips + m.boost < 0 || r.chips + m.boost > 4) return false;
            ItemStack sample = r.sample;
            if (m.filter == 1) {
                sample = p.getHeldItemOffhand().copy();
                if (sample.isEmpty()) return false;
                sample.setCount(1);
            } else if (m.filter == 2) {
                sample = ItemStack.EMPTY;
            }
            if (m.ae && (sample.isEmpty() || !Loader.isModLoaded("ae2"))) return false;
            if (m.boost > 0) {
                ItemStack chip = ItemStack.EMPTY;
                for (ItemStack stack : p.inventory.mainInventory) {
                    if (stack.getItem() == Omni.accelerator && !stack.hasTagCompound()) {
                        chip = stack;
                        break;
                    }
                }
                if (chip.isEmpty()) return false;
                chip.shrink(1);
            } else if (m.boost < 0 && !p.inventory.addItemStackToInventory(new ItemStack(Omni.accelerator))) {
                return false;
            }
            if (m.boost != 0) p.inventory.markDirty();
            r.chips += m.boost;
            r.source = m.source;
            r.across = m.across;
            r.ae = m.ae;
            r.face = EnumFacing.byIndex(m.side);
            r.channel = m.channel;
            r.sample = sample;
            r.reindex();
            r.save();
            p.sendStatusMessage(new TextComponentTranslation("omni.saved"), true);
            return true;
        }
    }
}
