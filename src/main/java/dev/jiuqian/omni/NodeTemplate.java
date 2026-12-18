package dev.jiuqian.omni;

import java.util.*;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

/** Only configuration travels with the tool. No authority, host identity, or cargo is copied. */
record NodeTemplate(UUID network,String label,boolean hidden,Upgrade tier,NBTTagCompound[] lanes) {
    private static final String KEY="Template";

    static boolean present(ItemStack tool) {
        var data=tool.getSubCompound(WrenchItem.DATA);
        return data!=null && data.hasKey(KEY,10);
    }

    static void clear(ItemStack tool) {
        var data=tool.getOrCreateSubCompound(WrenchItem.DATA);
        data.removeTag(KEY);
        data.removeTag("UseTemplate");
        data.removeTag("Array");
    }

    static boolean copy(EntityPlayerMP player,Matrix node) {
        ItemStack tool=player.getHeldItemMainhand();
        if(tool.getItem()!=Omni.wrench || !node.permits(player,false))return false;
        var book=NetworkBook.get(player.getServerWorld());
        if(node.net!=null && (book==null || !book.canUse(node.net,node.owner)))return false;
        var configs=new NBTTagCompound[Matrix.LANES];
        for(int i=0;i<configs.length;i++)configs[i]=Matrix.config(node.lanes[i]);
        var tag=new NBTTagCompound();
        String encoded=ConsolePresets.encode(configs);
        ConsolePresets.decode(encoded);
        tag.setString("Code",encoded);
        tag.setUniqueId("Owner",player.getUniqueID());
        if(node.net!=null)tag.setUniqueId("Net",node.net);
        tag.setString("Label",node.label);
        tag.setBoolean("Hidden",node.hidden);
        tag.setInteger("Tier",node.tier.ordinal());
        clear(tool);
        tool.getOrCreateSubCompound(WrenchItem.DATA).setTag(KEY,tag);
        player.inventory.markDirty();
        return true;
    }

    static NodeTemplate read(EntityPlayerMP player) {
        var tool=player.getHeldItemMainhand();
        if(tool.getItem()!=Omni.wrench || !present(tool))return null;
        var tag=tool.getSubCompound(WrenchItem.DATA).getCompoundTag(KEY);
        if(!tag.hasUniqueId("Owner") || !player.getUniqueID().equals(tag.getUniqueId("Owner")))return null;
        UUID net=tag.hasUniqueId("Net")?tag.getUniqueId("Net"):null;
        var book=NetworkBook.get(player.getServerWorld());
        if(net!=null && (book==null || !book.canUse(net,player.getUniqueID())))return null;
        String label=tag.getString("Label");
        if(!NetworkBook.text(label,0,32))return null;
        try{
            Upgrade tier=Upgrade.byId(tag.getInteger("Tier"));
            var configs=ConsolePresets.decode(tag.getString("Code"));
            for(var cfg:configs)if(!MatrixEdit.eligible(cfg))return null;
            return new NodeTemplate(net,label,tag.getBoolean("Hidden"),tier,configs);
        }catch(RuntimeException|LinkageError malformed){return null;}
    }

    boolean accepts(Matrix target) {return target.net==null || Objects.equals(target.net,network);}

    /** Face-connected hosts only. The loaded index never requests a chunk from the world. */
    List<Matrix> connected(Matrix start) {
        Map<BlockPos,Matrix> candidates=new HashMap<>();
        for(Matrix node:Matrix.loaded()){
            if(node.clip.world==start.clip.world&&node.onServer()&&start.owner.equals(node.owner)
                    &&start.clip.hostBlock!=null&&start.clip.hostBlock.equals(node.clip.hostBlock)&&accepts(node))
                candidates.put(node.position(),node);
        }
        var result=new ArrayList<Matrix>();
        var pending=new ArrayDeque<BlockPos>();
        pending.add(start.position());
        while(!pending.isEmpty()&&result.size()<65){
            BlockPos pos=pending.removeFirst();
            Matrix node=candidates.remove(pos);
            if(node==null)continue;
            result.add(node);
            for(var face:EnumFacing.values())pending.add(pos.offset(face));
        }
        return List.copyOf(result);
    }

    int required(List<Matrix> targets) {
        if(tier==Upgrade.BASE)return 0;
        return (int)targets.stream().filter(n->n.tier!=tier).count();
    }

    private static boolean plain(ItemStack stack,Item item) {
        return !stack.isEmpty()&&stack.getItem()==item&&!stack.hasTagCompound()&&stack.getItemDamage()==0;
    }

    static int count(EntityPlayerMP p,Item item) {
        int total=plain(p.getHeldItemOffhand(),item)?p.getHeldItemOffhand().getCount():0;
        for(var stack:p.inventory.mainInventory)if(plain(stack,item))total+=stack.getCount();
        return total;
    }

    static int take(EntityPlayerMP p,Item item,int limit) {
        int left=limit;
        if(plain(p.getHeldItemOffhand(),item)){
            int n=Math.min(left,p.getHeldItemOffhand().getCount());
            p.getHeldItemOffhand().shrink(n);
            left-=n;
        }
        for(var stack:p.inventory.mainInventory){
            if(left==0)break;
            if(plain(stack,item)){
                int n=Math.min(left,stack.getCount());
                stack.shrink(n);
                left-=n;
            }
        }
        if(limit!=left)p.inventory.markDirty();
        return limit-left;
    }

    static int missing(EntityPlayerMP p,Item item,int amount){
        int shortage=amount-count(p,item);
        if(shortage<=0)return 0;
        return shortage-WrenchItem.pull(p,p.getHeldItemMainhand(),new ItemStack(item),shortage,true);
    }

    private boolean supply(EntityPlayerMP p,List<Matrix> targets,int cost){
        if(cost==0)return true;
        Item item=tier.item();
        int paid=0;
        boolean complete=false;
        try{
            paid=take(p,item,cost);
            if(paid<cost)paid+=WrenchItem.pull(p,p.getHeldItemMainhand(),tier.stack(),cost-paid,false);
            complete=paid==cost && targets.stream().allMatch(n->writable(p,n)) && required(targets)==cost;
            return complete;
        }finally{
            if(!complete&&paid>0)ClipItem.returnInventory(p,new ItemStack(item,paid));
        }
    }

    private boolean writable(EntityPlayerMP p,Matrix target) {
        return accepts(target)&&!target.clip.restricted()&&target.permits(p,false)&&target.clip.hasHost()&&!target.hasUnsettled();
    }

    private record Before(Matrix node,Upgrade tier,UUID net,String label,boolean hidden,Matrix.Program[] programs){
        Before(Matrix node){
            this(node,node.tier,node.net,node.label,node.hidden,
                    Arrays.stream(node.lanes).map(Matrix.Program::capture).toArray(Matrix.Program[]::new));
        }

        void restore(){
            node.tier=tier;node.net=net;node.label=label;node.hidden=hidden;
            for(int i=0;i<programs.length;i++)programs[i].install(node.lanes[i]);
        }
    }

    boolean paste(EntityPlayerMP p,List<Matrix> targets,boolean keepLabel) {
        if(targets.isEmpty()||new HashSet<>(targets).size()!=targets.size())return false;
        for(var node:targets)if(!writable(p,node))return false;
        int need=required(targets);
        if(need>0 && missing(p,tier.item(),need)>0)return false;
        // Compile filters, quantities and exact recipes once, before taking any cards.
        var next=new Matrix.Program[lanes.length];
        for(int i=0;i<lanes.length;i++){
            next[i]=Matrix.Program.read(lanes[i],RouteFilter.read(lanes[i].getCompoundTag("Filter")));
        }
        var previous=targets.stream().map(Before::new).toList();
        if(!supply(p,targets,need))return false;
        try{
            for(var node:targets){
                node.tier=tier;
                if(!keepLabel)node.label=label;
                node.hidden=hidden;
                node.net=network;
                for(int i=0;i<next.length;i++)next[i].install(node.lanes[i]);
                node.apply();
            }
        }catch(RuntimeException|LinkageError failed){
            // Restore all physical card ownership before reindexing any route or paying a refund.
            previous.forEach(Before::restore);
            for(var old:previous)try{old.node.apply();}
            catch(RuntimeException|LinkageError problem){failed.addSuppressed(problem);}
            if(need>0)ClipItem.returnInventory(p,new ItemStack(tier.item(),need));
            throw failed;
        }
        var refunds=new EnumMap<Upgrade,Integer>(Upgrade.class);
        for(var old:previous)if(old.tier!=tier&&old.tier!=Upgrade.BASE)refunds.merge(old.tier,1,Integer::sum);
        refunds.forEach((card,n)->ClipItem.returnInventory(p,new ItemStack(card.item(),n)));
        return true;
    }
}
