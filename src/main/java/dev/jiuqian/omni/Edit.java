package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.network.simpleimpl.*;

/** Limit wire allocations, then validate the requested settings on the owning server thread. */
public final class Edit {
    public static boolean remote(EntityPlayerMP p, java.util.UUID id, java.util.function.BooleanSupplier gate) {
        Matrix m = Matrix.find(id);
        if (m == null || !m.permits(p,false) || gate == null || !gate.getAsBoolean()) return false;
        MatrixEdit.show(p,m,0,gate);
        return true;
    }
    static void show(EntityPlayerMP p, Relay r) {
        r.token = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        r.expires = r.getWorld().getTotalWorldTime() + 1200;
        Snapshot m = new Snapshot();
        m.where = r.getPos().toLong();
        m.entity = r.mount == null ? 0 : r.mount.getEntityId();
        m.token = r.token;
        m.channel = r.channel;
        m.source = r.source;
        m.across = r.across;
        m.ae = r.ae;
        m.side = r.mount == null ? r.face.getIndex() : r.mount.outward().getIndex();
        m.kind = r.medium;
        m.filter = r.filter.mode();
        m.selection = r.medium == 0 ? r.filter.selection() : r.resource;
        m.chips = r.chips;
        m.pending = r.quantity();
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
        int entity, side, action, filter, boost, kind;
        boolean source, across, ae;
        String channel = "", selection = "";
        byte[] ghost = new byte[0];

        @Override public void fromBytes(ByteBuf b) {
            where = b.readLong();
            token = b.readLong();
            entity = b.readInt();
            side = b.readUnsignedByte();
            filter = b.readUnsignedByte();
            action = b.readUnsignedByte();
            kind = b.readUnsignedByte();
            boost = b.readByte();
            source = b.readBoolean();
            across = b.readBoolean();
            ae = b.readBoolean();
            channel = get(b, 24);
            selection = get(b, 96);
            ghost = GhostData.read(b);
        }
        @Override public void toBytes(ByteBuf b) {
            b.writeLong(where).writeLong(token).writeInt(entity).writeByte(side)
                    .writeByte(filter).writeByte(action).writeByte(kind).writeByte(boost);
            b.writeBoolean(source).writeBoolean(across).writeBoolean(ae);
            put(b, channel, 24);
            put(b, selection, 96);
            GhostData.write(b,ghost);
        }
    }

    public static final class Snapshot extends Request {
        int chips, pending;
        boolean fault;
        String label = "";
        @Override public void fromBytes(ByteBuf b) {
            super.fromBytes(b);
            chips = b.readUnsignedByte();
            pending = Math.max(0,b.readInt());
            fault = b.readBoolean();
            label = get(b, 60);
        }
        @Override public void toBytes(ByteBuf b) {
            super.toBytes(b);
            b.writeByte(chips).writeInt(pending).writeBoolean(fault);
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
                boolean result;
                try { result = apply(player,m); }
                catch (RuntimeException malformed) { result = false; }
                if (!result) player.sendStatusMessage(new TextComponentTranslation("omni.rejected"), true);
            });
            return null;
        }

        private Relay resolve(WorldServer w, BlockPos at, int entity) {
            if (!Clip.usable(w,at)) return null;
            return entity == 0 && w.getTileEntity(at) instanceof Relay r ? r : null;
        }

        private ItemStack sampleOf(Request m, EntityPlayerMP p, Relay r) {
            if (m.kind != 0 || m.filter == 0) return ItemStack.EMPTY;
            if (m.action == 0) return r.sample;
            if (m.action == 1) return p.getHeldItemOffhand();
            NBTTagCompound ghost = GhostData.decode(m.ghost);
            GhostNbt.check(ghost);
            if (!ghost.hasKey("id",8) || !ghost.hasKey("Damage",2) || ghost.getString("id").length() > 128
                    || (ghost.hasKey("tag") && !ghost.hasKey("tag",10))
                    || ghost.getShort("Damage") < 0 || ghost.getShort("Damage") >= 32767
                    || ghost.getKeySet().stream().anyMatch(k -> !k.equals("id") && !k.equals("Damage") && !k.equals("tag")))
                return ItemStack.EMPTY;
            Item item = Item.REGISTRY.getObject(new ResourceLocation(ghost.getString("id")));
            if (item == null || item == net.minecraft.init.Items.AIR) return ItemStack.EMPTY;
            ItemStack sample = new ItemStack(item,1,ghost.getShort("Damage"));
            if (ghost.hasKey("tag",10)) sample.setTagCompound(ghost.getCompoundTag("tag").copy());
            return sample;
        }

        private boolean apply(EntityPlayerMP p, Request m) {
            if (p.getHeldItemMainhand().getItem() != Omni.wrench || m.side > 5
                    || m.filter > 4 || m.action > 2 || m.kind > 3 || Math.abs(m.boost) > 1
                    || (!m.channel.isEmpty() && !Policy.valid(m.channel))) return false;
            WorldServer world = p.getServerWorld();
            Relay r = resolve(world,BlockPos.fromLong(m.where),m.entity);
            if (r == null || !r.mayEdit(p) || r.fault || m.token <= 0 || r.token != m.token
                    || world.getTotalWorldTime() > r.expires || (r.mount == null && m.kind != 0)) return false;
            r.token = 0;
            if (r.hasCargo() || r.chips + m.boost < 0 || r.chips + m.boost > 4) return false;

            FilterPolicy filter;
            String resource = "";
            if (m.kind == 0) {
                ItemStack sample = sampleOf(m,p,r);
                String selection = m.filter == 2 || m.filter == 3 ? m.selection : "";
                filter = FilterPolicy.of(m.filter,sample,selection);
                if (m.ae && (m.filter != 1 || filter.sample().isEmpty() || !Loader.isModLoaded("ae2"))) return false;
            } else {
                filter = FilterPolicy.of(0, ItemStack.EMPTY, "");
                if (m.kind != 2) resource = m.selection;
                if (!resource.isEmpty() && !Policy.validResource(resource)) return false;
                if (m.kind == 1 && !resource.isEmpty() && FluidRegistry.getFluid(resource) == null) return false;
                if (m.kind == 3 && !Loader.isModLoaded("mekanism")) return false;
                if (m.ae && (m.kind != 1 || resource.isEmpty() || !Loader.isModLoaded("ae2"))) return false;
            }

            if (m.boost > 0) {
                ItemStack chip = ItemStack.EMPTY;
                for (ItemStack stack : p.inventory.mainInventory) {
                    if (stack.getItem() == Omni.accelerator && !stack.hasTagCompound()) {chip = stack; break;}
                }
                if (chip.isEmpty()) return false;
                chip.shrink(1);
            } else if (m.boost < 0 && !p.inventory.addItemStackToInventory(new ItemStack(Omni.accelerator))) return false;
            if (m.boost != 0) p.inventory.markDirty();
            r.chips += m.boost;
            r.source = m.source;
            r.across = m.across;
            r.ae = m.ae;
            r.medium = m.kind;
            r.resource = resource;
            if (r.mount == null) r.face = EnumFacing.byIndex(m.side);
            r.channel = m.channel;
            r.filter = filter;
            r.sample = filter.sample();
            r.reindex();
            r.save();
            p.sendStatusMessage(new TextComponentTranslation("omni.saved"), true);
            return true;
        }
    }
}
