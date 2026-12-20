package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.network.simpleimpl.*;

public final class MatrixEdit {
    static final UUID NONE = new UUID(0,0);
    private record Session(Matrix node,long ticket,int lane,long expires,BooleanSupplier gate,Map<Integer,Preview> previews) {}
    private record Preview(Set<UUID> targets,int cost) {
        static Preview of(NodeTemplate template,List<Matrix> nodes){
            var ids=new HashSet<UUID>();
            for(var node:nodes)ids.add(node.id());
            return new Preview(Set.copyOf(ids),template.required(nodes));
        }
        boolean matches(Preview other){return targets.equals(other.targets)&&cost==other.cost;}
    }
    private static final Map<UUID,Session> sessions = new HashMap<>();
    static void reset() { sessions.clear(); }
    static void logout(UUID player) { sessions.remove(player); }

    static void show(EntityPlayerMP p,Matrix m,int lane,BooleanSupplier gate) {
        show(p,m,lane,gate,0);
    }

    private static void show(EntityPlayerMP p,Matrix m,int lane,BooleanSupplier gate,long previous) {
        Session s = new Session(m,ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE),lane,
                p.world.getTotalWorldTime() + 12000,gate,new HashMap<>());
        sessions.put(p.getUniqueID(),s);
        publish(p,s,previous);
    }

    static void publish(EntityPlayerMP p,Session s,long previous) {
        Matrix m = s.node;
        View v = new View();
        v.ticket = s.ticket;
        v.previous=previous;
        v.hidden=m.hidden;
        v.restricted=m.clip.restricted();
        v.local=m.permits(p,true);
        v.host=m.position().toLong();
        v.outward=m.clip.outward().getIndex();
        for(var l:m.lanes)v.summary[l.index]=l.mask|(l.enabled?16:0)|(l.send?32:0)|(l.busy()?64:0);
        v.copyMode=WrenchItem.mode(p.getHeldItemMainhand())==WrenchItem.COPY && v.local;
        v.lane = s.lane;
        v.net = m.net == null ? NONE : m.net;
        v.label = m.label;
        v.tier=m.tier;
        v.lock = m.lanes[s.lane].busy();
        v.allLock = m.hasUnsettled();
        v.recoverable=m.lanes[s.lane].returnable();
        v.config = GhostData.encode(Matrix.config(m.lanes[v.lane]));
        NodeTemplate clip=v.local?NodeTemplate.read(p):null;
        if(clip!=null&&clip.accepts(m)){
            v.hasTemplate=true;
            v.templateLabel=clip.label();
            v.templateTier=clip.tier();
            var single=Preview.of(clip,List.of(m));
            var group=Preview.of(clip,!m.label.isEmpty()&&m.net!=null?matching(m):List.of());
            var chain=Preview.of(clip,clip.connected(m));
            s.previews.put(5,single);s.previews.put(6,group);s.previews.put(13,chain);
            v.needs=single.cost;v.groupNeeds=group.cost;v.chainNeeds=chain.cost;
            v.groupSize=group.targets.size();v.chainSize=chain.targets.size();
        }
        NetworkBook book = NetworkBook.get(p.getServerWorld());
        if (book != null) {
            v.choices = book.visible(p.getUniqueID()).stream().limit(128)
                    .map(e -> new Choice(e.id(),e.name())).toList();
            var entry = book.entry(m.net);
            if (entry != null && book.canUse(entry.id(),p.getUniqueID()))
                v.names=entry.labels().toArray(String[]::new);
            NetworkBook.Point bridge=book.bridge(m.id(),s.lane,m.net,m.owner);
            if (bridge!=null) {v.bridge=bridge.network(); v.bridgeLane=bridge.lane();}
        }
        for(var l:m.lanes)if(!l.name.isEmpty())v.names[l.index]=l.name;
        Omni.wire.sendTo(v,p);
    }

    record Choice(UUID id,String label) {}
    static String name(View v,UUID id) {
        if (NONE.equals(id)) return "—";
        return v.choices.stream().filter(e -> e.id.equals(id)).map(e -> (e.label.length()>16 ? e.label.substring(0,16)+"…" : e.label)+" #"+e.id.toString().substring(0,6)).findFirst().orElse("—");
    }
    private static void putId(ByteBuf b,UUID id) { b.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits()); }
    private static UUID getId(ByteBuf b) { return new UUID(b.readLong(),b.readLong()); }

    public static final class View implements IMessage {
        long ticket,previous,host;
        int lane,outward,groupSize,chainSize,needs,groupNeeds,chainNeeds;
        Upgrade tier=Upgrade.BASE,templateTier=Upgrade.BASE;
        boolean hidden,local,hasTemplate,pattern,rejected,copyMode,restricted;
        int[] summary=new int[Matrix.LANES];
        String[] names=Collections.nCopies(Matrix.LANES,"").toArray(String[]::new);
        UUID net = NONE, bridge = NONE;
        int bridgeLane;
        String label = "",templateLabel="";
        boolean lock,allLock,recoverable;
        byte[] config = new byte[0];
        boolean scan;
        List<Choice> choices = List.of();
        @Override public void toBytes(ByteBuf b) {
            b.writeLong(previous).writeLong(host).writeByte(outward).writeByte(groupSize).writeByte(chainSize).writeBoolean(copyMode)
                    .writeBoolean(hidden).writeBoolean(local).writeBoolean(restricted)
                    .writeBoolean(hasTemplate).writeBoolean(pattern).writeBoolean(rejected);
            for(int i=0;i<Matrix.LANES;i++){b.writeByte(summary[i]);Edit.put(b,names[i],24);}
            b.writeByte(needs).writeByte(groupNeeds).writeByte(chainNeeds).writeByte(templateTier.ordinal());
            b.writeLong(ticket).writeByte(lane).writeByte(tier.ordinal()).writeBoolean(lock).writeBoolean(allLock).writeBoolean(recoverable);
            putId(b,net); putId(b,bridge); b.writeByte(bridgeLane); Edit.put(b,label,32); Edit.put(b,templateLabel,32);
            GhostData.write(b,config);
            b.writeBoolean(scan);b.writeByte(choices.size());
            for (Choice e : choices) {putId(b,e.id); Edit.put(b,e.label,40);}
        }
        @Override public void fromBytes(ByteBuf b) {
            previous=b.readLong();host=b.readLong();outward=b.readUnsignedByte();groupSize=b.readUnsignedByte();chainSize=b.readUnsignedByte();copyMode=b.readBoolean();
            hidden=b.readBoolean();local=b.readBoolean();restricted=b.readBoolean();
            hasTemplate=b.readBoolean();pattern=b.readBoolean();rejected=b.readBoolean();
            if(outward>5||groupSize>65||chainSize>65)throw new IllegalArgumentException("Invalid node summary");
            for(int i=0;i<Matrix.LANES;i++){summary[i]=b.readUnsignedByte();names[i]=Edit.get(b,24);}
            needs=b.readUnsignedByte();groupNeeds=b.readUnsignedByte();chainNeeds=b.readUnsignedByte();
            templateTier=Upgrade.byId(b.readUnsignedByte());
            ticket=b.readLong();lane=b.readUnsignedByte();tier=Upgrade.byId(b.readUnsignedByte());
            lock=b.readBoolean();allLock=b.readBoolean();recoverable=b.readBoolean();
            net=getId(b); bridge=getId(b); bridgeLane=b.readUnsignedByte(); label=Edit.get(b,32); templateLabel=Edit.get(b,32);
            config=GhostData.read(b);
            scan=b.readBoolean();
            int count=b.readUnsignedByte();
            if (count > 128 || bridgeLane >= Matrix.LANES || lane >= Matrix.LANES) throw new IllegalArgumentException("Invalid view");
            List<Choice> decoded=new ArrayList<>();
            for (int i=0;i<count;i++) decoded.add(new Choice(getId(b),Edit.get(b,40)));
            if(b.isReadable())throw new IllegalArgumentException("Trailing view data");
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
            if(b.isReadable())throw new IllegalArgumentException("Trailing command data");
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
                View failure=new View();
                failure.ticket=m.ticket;failure.rejected=true;failure.pattern=m.op==10;
                Omni.wire.sendTo(failure,player);
                player.sendStatusMessage(new TextComponentTranslation(m.op==10?"omni.ext.pattern_unavailable":"omni.rejected"),true);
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
        if(c.op==10){
            if(!Loader.isModLoaded("ae2"))return false;
            var raw=dev.jiuqian.omni.integration.ae2s.AePatterns.recipe(p.getHeldItemOffhand(),p.world);
            if(raw==null)return false;
            View response=new View();response.ticket=s.ticket;response.pattern=true;
            response.config=GhostData.encode(RecipeSpec.read(raw).write());
            Omni.wire.sendTo(response,p);
            return true;
        }
        if(c.op==9)return scan(p,s,c.arg,c.label,c.config);
        boolean ok = switch (c.op) {
            case 0 -> settings(p,m,lane,c,book);
            case 1 -> {
                if (c.arg >= Matrix.LANES) yield false;
                show(p,m,c.arg,s.gate,s.ticket);
                yield true;
            }
            case 2 -> {
                if (!NetworkBook.text(c.label,1,40) || m.hasUnsettled()) yield false;
                UUID id=book.create(p.getUniqueID(),c.label);
                yield id != null && m.changeNetwork(id);
            }
            case 3 -> card(p,m,c.arg,c.label);
            case 4 -> m.permits(p,true)&&NodeTemplate.copy(p,m);
            case 5,6,13 -> {
                if(p.getHeldItemMainhand().getItem()!=Omni.wrench||!m.permits(p,true))yield false;
                NodeTemplate template=NodeTemplate.read(p);
                Preview seen=s.previews.get(c.op);
                if(template==null||seen==null||!template.accepts(m))yield false;
                if(c.op==6&&(m.label.isEmpty()||!book.canUse(m.net,m.owner)))yield false;
                List<Matrix> targets=c.op==5?List.of(m):c.op==6?matching(m):template.connected(m);
                yield targets.size()<=64 && seen.matches(Preview.of(template,targets))
                        && template.paste(p,targets,c.op==6);
            }
            case 7 -> !lane.busy() && lane.send && !NONE.equals(c.network)
                    && book.setBridge(m.id(),s.lane,m.owner,m.net,c.network,c.arg);
            case 8 -> !lane.busy() && book.setBridge(m.id(),s.lane,m.owner,m.net,null,0);
            case 11 -> lane.recover();
            case 12 -> {
                if(p.getHeldItemMainhand().getItem()!=Omni.wrench||!m.permits(p,true))yield false;
                NodeTemplate.clear(p.getHeldItemMainhand());
                p.inventory.markDirty();yield true;
            }
            default -> false;
        };
        if (!ok) return false;
        if(c.op==7||c.op==8)lane.apply();
        if (c.op != 1) {
            show(p,m,s.lane,s.gate,s.ticket);
            p.sendStatusMessage(new TextComponentTranslation("omni.saved"),true);
        }
        return true;
    }

    private static List<Matrix> matching(Matrix m){
        return Matrix.loaded().stream().filter(q->m.owner.equals(q.owner)&&m.net.equals(q.net)&&m.label.equals(q.label))
                .limit(65).toList();
    }

    static boolean eligible(NBTTagCompound n) {
        if (!Matrix.validConfig(n)) return false;
        int nativeBits=n.getInteger("Native");
        // Filters still apply in the transfer path; unconfigured native mode enumerates a bounded ME page.
        return (nativeBits == 0 || Loader.isModLoaded("ae2"))
                && ((n.getInteger("Media") & 8) == 0 || Loader.isModLoaded("mekanism"));
    }

    private static boolean settings(EntityPlayerMP p,Matrix m,Matrix.Lane lane,Command c,NetworkBook book) {
        if (c.arg>1 || lane.busy() || !NetworkBook.text(c.label,0,32)) return false;
        NBTTagCompound n=GhostData.decode(c.config);
        RouteFilter bank=RouteFilter.read(n.getCompoundTag("Filter"));
        UUID requested=NONE.equals(c.network) ? null : c.network;
        if (!eligible(n) || n.getInteger("Delay")<m.tier.minDelay || requested != null && !book.canUse(requested,p.getUniqueID())) return false;
        for(int k=0;k<Matrix.MEDIA;k++){
            var amount=Policy.parse(n.getString("Amount"+k));
            if(amount.compareTo(Policy.capacity(k,m.tier))>0 ||
                    n.getInteger("Batch"+k)>Policy.slice(Policy.limit(k,m.tier,amount)))return false;
        }
        boolean switching=!Objects.equals(requested,m.net);
        if (switching&&!m.changeNetwork(requested)) return false;
        Matrix.configure(lane,n,bank);
        m.label=c.label;
        m.hidden=c.arg==1;
        lane.apply();m.clip.refreshSignal();m.save();
        return true;
    }

    private static boolean scan(EntityPlayerMP p,Session s,int face,String text,byte[] raw){
        if(face<0||face>5||raw.length!=0||!text.matches("[0-9]{1,3}"))return false;
        int page=Integer.parseInt(text);
        if(page>=272)return false;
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
        var gases=dev.jiuqian.omni.integration.ports.ResourcePort.open(tile,access,s.node.owner,RouteFilter.GAS,false,"");
        int gasCount=gases==null?0:gases.visibleTanks(),gasSlots=Math.min(64,gasCount);
        int rawSlots=inventory==null?0:Math.max(0,inventory.getSlots());
        int rawTanks=props==null?0:props.length;
        int slots=Math.min(2048,rawSlots),fluids=Math.min(64,rawTanks);
        NBTTagCompound out=new NBTTagCompound();
        out.setInteger("Face",face);out.setInteger("Page",page);
        out.setBoolean("More",page*8+8<slots+fluids+gasSlots);
        boolean trimmed=rawSlots>slots||rawTanks>fluids||gasCount>gasSlots;
        int found=0;
        for(int i=0;i<8&&page*8+i<slots+fluids+gasSlots;i++){
            int row=page*8+i;
            String key="R"+i;
            try{
                NBTTagCompound ghost;
                if(row<slots){
                    ItemStack stack=inventory.getStackInSlot(row);
                    if(stack==null||stack.isEmpty())continue;
                    ghost=RouteFilter.itemGhost(stack);
                }else if(row<slots+fluids){
                    var tank=props[row-slots];
                    var value=tank==null?null:tank.getContents();
                    if(value==null||value.amount<=0)continue;
                    ghost=RouteFilter.fluidGhost(value);
                }else{
                    String gas=gases.gasInTank(row-slots-fluids);
                    if(gas.isEmpty())continue;
                    ghost=RouteFilter.resourceGhost(RouteFilter.GAS,gas,null);
                }
                out.setInteger("Index"+i,row<slots?row:row<slots+fluids?row-slots:row-slots-fluids);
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

    /** The client only selects a slot. Both the item and the installed card come from server state. */
    private static boolean card(EntityPlayerMP p,Matrix m,int slot,String expected) {
        if(!m.permits(p,true)||!m.clip.hasHost()||m.hasUnsettled()||p.getHeldItemMainhand().getItem()!=Omni.wrench
                ||!p.inventory.getItemStack().isEmpty())return false;
        Upgrade before=m.tier;
        if(slot==255){
            if(before==Upgrade.BASE||!before.id.equals(expected))return false;
            if(!ClipItem.store(p,before.stack()))return false;
            m.changeTier(Upgrade.BASE);
        }else{
            if(slot>=36)return false;
            ItemStack stack=p.inventory.getStackInSlot(slot);
            Upgrade next=Upgrade.of(stack);
            if(next==Upgrade.BASE||next==before||!(before.id+"/"+next.id).equals(expected))return false;
            ItemStack old=before.stack();
            if(stack.getCount()==1)p.inventory.setInventorySlotContents(slot,old);
            else{
                if(!old.isEmpty()&&!ClipItem.store(p,old))return false;
                stack.shrink(1);
            }
            m.changeTier(next);
        }
        p.inventory.markDirty();
        p.inventoryContainer.detectAndSendChanges();
        return true;
    }
}
