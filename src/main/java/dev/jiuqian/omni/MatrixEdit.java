package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.network.simpleimpl.*;

public final class MatrixEdit {
    private static final UUID NONE = new UUID(0,0);
    private record Session(Matrix node,long ticket,int lane,long expires,BooleanSupplier gate) {}
    private record Clipboard(UUID network,NBTTagCompound[] configs) {}
    private static final Map<UUID,Session> sessions = new HashMap<>();
    private static final Map<UUID,Clipboard> copied = new HashMap<>();
    static void reset() { sessions.clear(); copied.clear(); }
    static void logout(UUID player) { sessions.remove(player); copied.remove(player); }

    static void show(EntityPlayerMP p,Matrix m,int lane,BooleanSupplier gate) {
        Session s = new Session(m,ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE),lane,
                p.world.getTotalWorldTime() + 1200,gate);
        sessions.put(p.getUniqueID(),s);
        publish(p,s);
    }

    static void publish(EntityPlayerMP p,Session s) {
        Matrix m = s.node;
        View v = new View();
        v.ticket = s.ticket;
        v.lane = s.lane;
        v.net = m.net == null ? NONE : m.net;
        v.label = m.label;
        v.chips = m.chips;
        v.dim = m.dimModule || m.legacyDim;
        v.nativeModule = m.aeModule || m.legacyAE;
        v.eternal = m.eternal;
        v.lock = m.lanes[s.lane].busy();
        v.allLock = m.hasUnsettled();
        v.recoverable=m.lanes[s.lane].returnable();
        v.config = GhostData.encode(Matrix.config(m.lanes[v.lane]));
        Clipboard clip=copied.get(p.getUniqueID());
        if(clip!=null&&Objects.equals(clip.network,m.net))
            v.clipFilter=GhostData.encode(clip.configs[v.lane].getCompoundTag("Filter"));
        NetworkBook book = NetworkBook.get(p.getServerWorld());
        if (book != null) {
            v.choices = book.visible(p.getUniqueID()).stream().limit(128)
                    .map(e -> new Choice(e.id(),e.name())).toList();
            var entry = book.entry(m.net);
            if (entry != null && book.canUse(entry.id(),p.getUniqueID()))
                v.laneName = entry.labels().get(s.lane);
            NetworkBook.Point bridge=book.bridge(m.id(),s.lane,m.net,m.owner);
            if (bridge!=null) {v.bridge=bridge.network(); v.bridgeLane=bridge.lane();}
        }
        Omni.wire.sendTo(v,p);
    }

    record Choice(UUID id,String label) {}
    static String name(View v) { return name(v,v.net); }
    static String name(View v,UUID id) {
        if (NONE.equals(id)) return "—";
        return v.choices.stream().filter(e -> e.id.equals(id)).map(e -> (e.label.length()>16 ? e.label.substring(0,16)+"…" : e.label)+" #"+e.id.toString().substring(0,6)).findFirst().orElse("—");
    }
    static void next(View v) {v.net=next(v,v.net);}
    static UUID next(View v,UUID current) {
        for (int j = 0; j < v.choices.size(); j++) {
            if (v.choices.get(j).id.equals(current)) {
                return j + 1 < v.choices.size() ? v.choices.get(j + 1).id : NONE;
            }
        }
        return v.choices.isEmpty() ? NONE : v.choices.get(0).id;
    }
    private static void putId(ByteBuf b,UUID id) { b.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits()); }
    private static UUID getId(ByteBuf b) { return new UUID(b.readLong(),b.readLong()); }

    public static final class View implements IMessage {
        long ticket;
        int lane,chips;
        UUID net = NONE, bridge = NONE;
        int bridgeLane;
        String label = "",laneName = "";
        boolean dim,nativeModule,eternal,lock,allLock,recoverable;
        byte[] config = new byte[0];
        boolean scan;
        byte[] clipFilter=new byte[0];
        List<Choice> choices = List.of();
        @Override public void toBytes(ByteBuf b) {
            b.writeLong(ticket).writeByte(lane).writeByte(chips).writeBoolean(dim)
                    .writeBoolean(nativeModule).writeBoolean(eternal).writeBoolean(lock).writeBoolean(allLock).writeBoolean(recoverable);
            putId(b,net); putId(b,bridge); b.writeByte(bridgeLane); Edit.put(b,label,32); Edit.put(b,laneName,24);
            GhostData.write(b,config);
            b.writeBoolean(scan);GhostData.write(b,clipFilter);b.writeByte(choices.size());
            for (Choice e : choices) {putId(b,e.id); Edit.put(b,e.label,40);}
        }
        @Override public void fromBytes(ByteBuf b) {
            ticket=b.readLong(); lane=b.readUnsignedByte(); chips=b.readUnsignedByte(); dim=b.readBoolean();
            nativeModule=b.readBoolean(); eternal=b.readBoolean(); lock=b.readBoolean(); allLock=b.readBoolean();recoverable=b.readBoolean();
            net=getId(b); bridge=getId(b); bridgeLane=b.readUnsignedByte(); label=Edit.get(b,32); laneName=Edit.get(b,24);
            config=GhostData.read(b);
            scan=b.readBoolean();clipFilter=GhostData.read(b);
            int count=b.readUnsignedByte();
            if (count > 128 || bridgeLane >= Matrix.LANES || lane >= Matrix.LANES || chips > 4) throw new IllegalArgumentException("Invalid view");
            List<Choice> decoded=new ArrayList<>();
            for (int i=0;i<count;i++) decoded.add(new Choice(getId(b),Edit.get(b,40)));
            choices=decoded;
        }
    }

    public static final class Command implements IMessage {
        long ticket;
        int op,arg;
        UUID network = NONE;
        String label = "";
        byte[] config = new byte[0];
        @Override public void toBytes(ByteBuf b) {
            b.writeLong(ticket).writeByte(op).writeByte(arg);
            putId(b,network);
            Edit.put(b,label,40);
            GhostData.write(b,config);
        }
        @Override public void fromBytes(ByteBuf b) {
            ticket=b.readLong(); op=b.readUnsignedByte(); arg=b.readUnsignedByte();
            network=getId(b); label=Edit.get(b,40); config=GhostData.read(b);
        }
    }

    public static final class Show implements IMessageHandler<View,IMessage> {
        @Override public IMessage onMessage(View view,MessageContext ctx) { MatrixPanel.open(view); return null; }
    }
    public static final class Apply implements IMessageHandler<Command,IMessage> {
        @Override public IMessage onMessage(Command m,MessageContext ctx) {
            EntityPlayerMP player=ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                try {
                    if (execute(player,m)) return;
                } catch (RuntimeException | LinkageError rejected) {
                    Omni.log.debug("Rejected matrix edit",rejected);
                }
                player.sendStatusMessage(new TextComponentTranslation("omni.rejected"),true);
            });
            return null;
        }
    }

    private static boolean execute(EntityPlayerMP p,Command c) {
        Session s = sessions.get(p.getUniqueID());
        if (s == null || c.ticket != s.ticket || s.expires < p.world.getTotalWorldTime()
                || !s.node.permits(p,false) || !s.gate.getAsBoolean()) return false;
        Matrix m = s.node;
        Matrix.Lane lane = m.lanes[s.lane];
        NetworkBook book = NetworkBook.get(p.getServerWorld());
        if (book == null) return false;
        if(c.op==9)return scan(p,s,c.arg,c.label,c.config);
        boolean ok = switch (c.op) {
            case 0 -> settings(p,m,lane,c,book);
            case 1 -> {
                if (c.arg >= Matrix.LANES) yield false;
                show(p,m,c.arg,s.gate);
                yield true;
            }
            case 2 -> {
                if (!NetworkBook.text(c.label,1,40) || m.hasUnsettled()) yield false;
                UUID id=book.create(p.getUniqueID(),c.label);
                yield id != null && m.changeNetwork(id);
            }
            case 3 -> module(p,m,c.arg);
            case 4 -> {
                NBTTagCompound[] configs = new NBTTagCompound[Matrix.LANES];
                for (int i=0;i<configs.length;i++) configs[i]=Matrix.config(m.lanes[i]);
                copied.put(p.getUniqueID(),new Clipboard(m.net,configs));
                yield true;
            }
            case 5 -> paste(p,m,List.of(m));
            case 6 -> {
                if (m.label.isEmpty() || m.net == null || !book.canUse(m.net,m.owner)) yield false;
                List<Matrix> matching=Matrix.loaded().stream()
                    .filter(q -> p.getUniqueID().equals(q.owner) && m.net.equals(q.net) && m.label.equals(q.label))
                    .limit(65).toList();
                yield !matching.isEmpty() && matching.size() <= 64 && paste(p,m,matching);
            }
            case 7 -> !lane.busy() && lane.send && !NONE.equals(c.network)
                    && book.setBridge(m.id(),s.lane,m.owner,m.net,c.network,c.arg);
            case 8 -> !lane.busy() && book.setBridge(m.id(),s.lane,m.owner,m.net,null,0);
            case 11 -> lane.recover();
            default -> false;
        };
        if (!ok) return false;
        if (c.op != 1) {
            if (c.op == 0) sessions.remove(p.getUniqueID(),s);
            else show(p,m,s.lane,s.gate);
            p.sendStatusMessage(new TextComponentTranslation("omni.saved"),true);
        }
        return true;
    }

    static boolean eligible(Matrix m,NBTTagCompound n,RouteFilter bank) {
        if (!Matrix.validConfig(n)) return false;
        int nativeBits=n.getInteger("Native");
        if(!RecipeSpec.read(n.getCompoundTag("Recipe")).empty() && !n.getBoolean("Send"))return false;
        if (n.getBoolean("Across") && !m.dimModule && !m.legacyDim) return false;
        // Filters still apply in the transfer path; unconfigured native mode enumerates a bounded ME page.
        return (nativeBits == 0 || ((m.aeModule || m.legacyAE) && Loader.isModLoaded("ae2")))
                && ((n.getInteger("Media") & 8) == 0 || Loader.isModLoaded("mekanism"));
    }

    private static boolean settings(EntityPlayerMP p,Matrix m,Matrix.Lane lane,Command c,NetworkBook book) {
        if (lane.busy() || !NetworkBook.text(c.label,0,32)) return false;
        NBTTagCompound n=GhostData.decode(c.config);
        RouteFilter bank=RouteFilter.read(n.getCompoundTag("Filter"));
        UUID requested=NONE.equals(c.network) ? null : c.network;
        if (!eligible(m,n,bank) || requested != null && !book.canUse(requested,p.getUniqueID())) return false;
        if (!m.changeNetwork(requested)) return false;
        Matrix.configure(lane,n,bank);
        m.label=c.label;
        m.apply();
        return true;
    }

    private static boolean paste(EntityPlayerMP p,Matrix origin,List<Matrix> targets) {
        Clipboard c=copied.get(p.getUniqueID());
        if (c == null || !Objects.equals(origin.net,c.network)) return false;
        RouteFilter[] banks=new RouteFilter[Matrix.LANES];
        for (int i=0;i<banks.length;i++) banks[i]=RouteFilter.read(c.configs[i].getCompoundTag("Filter"));
        for (Matrix target : targets) {
            if (!target.permits(p,false) || target.hasUnsettled() || !Objects.equals(origin.net,target.net)) return false;
            for (int i=0;i<banks.length;i++) if (!eligible(target,c.configs[i],banks[i])) return false;
        }
        for (Matrix target : targets) {
            for (int i=0;i<banks.length;i++) Matrix.configure(target.lanes[i],c.configs[i],banks[i]);
            target.apply();
        }
        return true;
    }

    private static boolean scan(EntityPlayerMP p,Session s,int face,String text,byte[] raw){
        if(face<0||face>5||raw.length!=0||!text.matches("[0-9]{1,3}"))return false;
        int page=Integer.parseInt(text);
        if(page>264)return false;
        var world=s.node.clip.world;
        var pos=s.node.clip.host();
        if(!s.node.clip.hasHost()||!world.isBlockModifiable(p,pos))return false;
        var tile=world.getTileEntity(pos);
        if(tile==null||tile.isInvalid())return false;
        var access=net.minecraft.util.EnumFacing.byIndex(face);
        if(!p.canPlayerEdit(pos,access,p.getHeldItemMainhand()))return false;
        var itemCap=net.minecraftforge.items.CapabilityItemHandler.ITEM_HANDLER_CAPABILITY;
        var liquidCap=net.minecraftforge.fluids.capability.CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
        var inventory=itemCap==null?null:tile.getCapability(itemCap,access);
        var tanks=liquidCap==null?null:tile.getCapability(liquidCap,access);
        var props=tanks==null?null:tanks.getTankProperties();
        int rawSlots=inventory==null?0:Math.max(0,inventory.getSlots());
        int rawTanks=props==null?0:props.length;
        int slots=Math.min(2048,rawSlots),fluids=Math.min(64,rawTanks);
        NBTTagCompound out=new NBTTagCompound();
        out.setInteger("Face",face);out.setInteger("Page",page);
        out.setBoolean("More",page*8+8<slots+fluids);
        boolean trimmed=rawSlots>slots||rawTanks>fluids;
        int found=0;
        for(int i=0;i<8&&page*8+i<slots+fluids;i++){
            int row=page*8+i;
            String key="R"+i;
            try{
                NBTTagCompound ghost;
                if(row<slots){
                    ItemStack stack=inventory.getStackInSlot(row);
                    if(stack==null||stack.isEmpty())continue;
                    ghost=RouteFilter.itemGhost(stack);
                }else{
                    var tank=props[row-slots];
                    var value=tank==null?null:tank.getContents();
                    if(value==null||value.amount<=0)continue;
                    ghost=RouteFilter.fluidGhost(value);
                }
                out.setTag(key,ghost);
                GhostNbt.checkBank(out);
                found++;
            }catch(RuntimeException badSample){
                out.removeTag(key);trimmed=true;
            }
        }
        out.setBoolean("Trimmed",trimmed);out.setBoolean("Empty",found==0);
        View view=new View();view.ticket=s.ticket;view.lane=s.lane;view.scan=true;
        view.config=GhostData.encode(out);
        Omni.wire.sendTo(view,p);return true;
    }

    private static boolean module(EntityPlayerMP p,Matrix m,int arg) {
        int slot=arg & 7;
        boolean remove=(arg & 8) != 0;
        if (arg > 14 || slot > 6 || !m.permits(p,true) || m.hasUnsettled()
                || p.getHeldItemMainhand().getItem() != Omni.wrench) return false;
        Item item=slot < 4 ? Omni.accelerator : slot == 4 ? Omni.dimensional : slot == 5 ? Omni.nativeChip : Omni.eternal;
        if (remove) {
            if (slot < 4 ? slot != m.chips-1
                    : slot == 4 ? !m.dimModule || m.legacyDim
                    : slot == 5 ? !m.aeModule || m.legacyAE : !m.eternal) return false;
            if (slot == 4 && Arrays.stream(m.lanes).anyMatch(l -> l.across)) return false;
            if (slot == 5 && Arrays.stream(m.lanes).anyMatch(l -> l.nativeBits != 0)) return false;
            if (!p.inventory.addItemStackToInventory(new ItemStack(item))) return false;
            if (!m.module(p,slot,true)) throw new IllegalStateException("Upgrade changed during removal");
        } else {
            if (slot < 4 ? slot != m.chips || (slot == 3 && m.eternal)
                    : slot == 4 ? m.dimModule || m.legacyDim
                    : slot == 5 ? m.aeModule || m.legacyAE : m.eternal || m.chips == 4) return false;
            if (slot == 5 && !Loader.isModLoaded("ae2")) return false;
            ItemStack found=ItemStack.EMPTY;
            for (ItemStack stack:p.inventory.mainInventory)
                if (stack.getItem() == item && !stack.hasTagCompound()) {found=stack;break;}
            if (found.isEmpty() || !m.module(p,slot,false)) return false;
            found.shrink(1);
        }
        p.inventory.markDirty();
        return true;
    }
}
