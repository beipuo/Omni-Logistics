package dev.jiuqian.omni;

import java.util.*;
import dev.jiuqian.omni.integration.ae2s.AeBridge;
import dev.jiuqian.omni.integration.ports.ResourcePort;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.items.IItemHandler;

/**
 * A whole-set freight transaction is collected before any delivery. The destination is pinned.
 * Forge does not grant an external multi-inventory reservation; acknowledgments are journaled
 * by mutation and uncertain side effects are quarantined, not automatically replayed.
 */
final class RecipeTransfer {
    private record Path(RecipeSpec.Need need,Relay source,Relay sink,TileEntity srcTile,TileEntity dstTile,
                        RouteFilter.Target a,RouteFilter.Target b,IItemHandler sourceItem,IItemHandler sinkItem,
                        ResourcePort sourceFluid,ResourcePort sinkFluid) {
        boolean readySource(){return source.live()&&source.targetTile()==srcTile;}
        boolean readySink(){return sink.live()&&sink.targetTile()==dstTile&&source.canReach(sink);}
        boolean item(){return need.kind()==0;}
    }
    private record Choice(Matrix.Lane lane,int sets) {}

    static void tick(Relay driver,Matrix.Lane lane){
        RecipeLedger ledger=lane.ledger;
        RecipeSpec spec=lane.recipe;
        if(ledger.fault){note(lane,"fault");return;}
        try{
            if(ledger.returning){returnToSource(lane);return;}
            if(!ledger.active()){
                Choice candidate=null;
                List<Relay> receivers=driver.recipients();
                int attempts=driver.attempts(receivers);
                for(int i=0;i<attempts&&candidate==null;i++){
                    Relay peer=receivers.get(i);
                    candidate=plan(lane,peer.lane);
                }
                if(candidate==null){driver.blocked(receivers,attempts);note(lane,spec.blocking?"blocking":"recipe_wait");return;}
                Matrix.Lane sink=candidate.lane;
                driver.selected(sink.peers[driver.medium]);
                ledger.begin(sink.peers[driver.medium].mount.matrix.id(),sink.index,candidate.sets,spec.needs.size());
                driver.save();
            }
            Matrix receiver=Matrix.find(ledger.target);
            if(receiver==null||ledger.lane<0||ledger.lane>=Matrix.LANES){note(lane,"pinned_unloaded");return;}
            Matrix.Lane sink=receiver.lanes[ledger.lane];
            List<Path> paths=paths(lane,sink,ledger.sending);
            if(paths==null){note(lane,"pinned_blocked");return;}
            int[] budget={lane.limit(0),lane.limit(1)};
            note(lane,ledger.sending?"delivering":"collecting");
            if(!ledger.sending){
                for(int i=0;i<paths.size();i++){
                    Path p=paths.get(i);
                    int kind=p.need.kind(),setAmount=p.need.count()*ledger.sets;
                    int want=Math.min(budget[kind],setAmount-ledger.gathered[i]);
                    int moved=wantedCollect(p,want,ledger,i);
                    budget[kind]-=moved;
                }
                for(int i=0;i<paths.size();i++)if(ledger.gathered[i]<paths.get(i).need.count()*ledger.sets)return;
                ledger.sending=true;driver.save();
                return; // never spend the gathering budget twice this tick
            }
            for(int i=0;i<paths.size();i++){
                Path p=paths.get(i);int kind=p.need.kind();
                int moved=deliver(p,Math.min(budget[kind],ledger.held(i)),ledger,i);
                budget[kind]-=moved;
                if(moved>0){
                    var accepted=java.math.BigInteger.valueOf(moved);
                    lane.count(kind,accepted);sink.count(kind,accepted);
                }
            }
            for(int i=0;i<paths.size();i++)if(ledger.held(i)>0)return;
            ledger.clear();driver.save();
        }catch(RuntimeException|LinkageError unknown){
            ledger.fault=true;driver.save();note(lane,"fault");
            Omni.log.error("Recipe freight stopped; no ambiguous handler write will replay. Node {} lane {}",
                    driver.mount.matrix.id(),lane.index,unknown);
        }
    }

    private static void returnToSource(Matrix.Lane lane){
        RecipeLedger l=lane.ledger;
        int[] budget={lane.limit(0),lane.limit(1)};
        note(lane,"return_pending");
        for(int i=0;i<lane.recipe.needs.size();i++){
            RecipeSpec.Need n=lane.recipe.needs.get(i);
            Relay source=lane.peers[n.kind()];
            int want=Math.min(budget[n.kind()],l.held(i));
            TileEntity host=source.targetTile();
            if(want<=0||host==null||!source.live())continue;
            if(n.kind()==0){
                IItemHandler h=source.endpointFor(host,source.accessFace(),n.item());
                if(h==null)continue;
                int[] slots=ItemPort.slots(h,lane.bank.target(n.item()));
                if(source.ae&&h instanceof AeBridge bridge&&slots.length>0){
                    l.armed=true;source.save();
                    int got=bridge.commitWhole(n.item(),want,true);
                    if(got>0)source.recipeProgress();
                    l.shipped[i]+=got;budget[n.kind()]-=got;l.armed=false;source.save();
                    continue;
                }
                for(int slot:ItemPort.insertionOrder(h,n.item(),slots)){
                    int offer=Math.min(want,n.item().getMaxStackSize());
                    if(offer<=0||source.targetTile()!=host)break;
                    l.armed=true;source.save();
                    int got=ItemPort.accepted(n.item(),offer,h.insertItem(slot,ItemPort.stackOf(n.item(),offer),false));
                    if(got>0)source.recipeProgress();
                    l.shipped[i]+=got;want-=got;budget[n.kind()]-=got;l.armed=false;source.save();
                }
            }else{
                NBTTagCompound key=n.parcel(want);
                ResourcePort h=BulkPort.exactEndpoint(source,false,lane.bank.target(n.kind(),key),key);
                if(h==null)continue;
                l.armed=true;source.save();
                NBTTagCompound out=h.send(key,want);
                int sent=want-h.count(out);
                if(sent<0||(!out.isEmpty()&&!h.matches(key,out)))throw new IllegalStateException("Invalid recovery reply");
                if(sent>0)source.recipeProgress();
                l.shipped[i]+=sent;budget[n.kind()]-=sent;l.armed=false;source.save();
            }
        }
        for(int i=0;i<l.gathered.length;i++)if(l.held(i)>0)return;
        l.clear();lane.peers[lane.recipe.driver()].save();
    }

    private static void note(Matrix.Lane lane,String state){
        for(int k=0;k<2;k++)if(lane.recipe.uses(k))lane.note(k,state);
    }

    private static Choice plan(Matrix.Lane source,Matrix.Lane sink){
        List<Path> paths=paths(source,sink,false);
        if(paths==null)return null;
        int aim=source.recipe.sets;
        if(aim==0){
            aim=64;
            for(int kind=0;kind<2;kind++){
                int total=0;for(Path p:paths)if(p.need.kind()==kind)total+=p.need.count();
                if(total>0)aim=Math.min(aim,Math.max(1,source.limit(kind)/total));
            }
        }
        if(canStage(paths,aim,source.recipe.blocking))return new Choice(sink,aim);
        if(source.recipe.sets>0||aim==1||!canStage(paths,1,source.recipe.blocking))return null;
        int lo=2,hi=aim-1,possible=1;
        while(lo<=hi){
            int trial=(lo+hi)>>>1;
            if(canStage(paths,trial,source.recipe.blocking)){possible=trial;lo=trial+1;}
            else hi=trial-1;
        }
        return new Choice(sink,possible);
    }

    private static List<Path> paths(Matrix.Lane source,Matrix.Lane sink,boolean sending){
        List<Path> result=new ArrayList<>();
        for(RecipeSpec.Need ingredient:source.recipe.needs){
            int kind=ingredient.kind();
            Relay a=source.peers[kind],b=sink.peers[kind];
            if(!a.canReach(b)||!a.signal())return null;
            TileEntity src=a.targetTile(),dst=b.targetTile();
            if((!sending&&src==null)||dst==null||src==dst)return null;
            RouteFilter.Target left,right;
            if(kind==0){
                ItemStack key=ingredient.item();
                if(!a.matches(key)||!b.matches(key))return null;
                left=combine(source.bank.target(key),sourceCard(ingredient.target()));
                right=combine(ItemPort.fallbackFace(sink.bank.target(key),source.bank.target(key)),ingredient.target());
                if(left==null||right==null)return null;
                IItemHandler ah=src==null?null:a.endpointFor(src,a.accessFace(),key);
                IItemHandler bh=b.endpointFor(dst,ItemPort.receiving(b,right),key);
                if((!sending&&ah==null)||bh==null||ah==bh||ah!=null&&a.ae&&b.ae&&AeBridge.sameGrid(ah,bh))return null;
                result.add(new Path(ingredient,a,b,src,dst,left,right,ah,bh,null,null));
            }else{
                NBTTagCompound id=ingredient.fluid();
                if(!a.matches(id)||!b.matches(id))return null;
                left=combine(source.bank.target(kind,id),sourceCard(ingredient.target()));
                right=combine(ItemPort.fallbackFace(sink.bank.target(kind,id),source.bank.target(kind,id)),ingredient.target());
                if(left==null||right==null)return null;
                ResourcePort ah=src==null?null:BulkPort.exactEndpoint(a,false,left,id);
                ResourcePort bh=BulkPort.exactEndpoint(b,true,right,id);
                if((!sending&&ah==null)||bh==null||ResourcePort.sameGrid(ah,bh))return null;
                result.add(new Path(ingredient,a,b,src,dst,left,right,null,null,ah,bh));
            }
        }
        return result;
    }

    private static RouteFilter.Target combine(RouteFilter.Target receiver,RouteFilter.Target card){
        int[] a=receiver.slots(),b=card.slots(),slots;
        if(a.length==0)slots=b;
        else if(b.length==0)slots=a;
        else{
            slots=Arrays.stream(a).filter(x->Arrays.stream(b).anyMatch(y->y==x)).toArray();
            if(slots.length==0)return null;
        }
        int stock=receiver.stock()<0?card.stock():card.stock()<0?receiver.stock():Math.min(receiver.stock(),card.stock());
        int limit=receiver.limit()==0?card.limit():card.limit()==0?receiver.limit():Math.min(receiver.limit(),card.limit());
        return new RouteFilter.Target(receiver.face()<0?card.face():receiver.face(),slots,
                    Math.max(receiver.keep(),card.keep()),stock,limit,receiver.split()||card.split());
    }

    private static RouteFilter.Target sourceCard(RouteFilter.Target card){
        return new RouteFilter.Target(-1,new int[0],card.keep(),-1,card.limit(),false);
    }
    private static RouteFilter.Target entire(RouteFilter.Target rule){
        return new RouteFilter.Target(rule.face(),rule.slots(),rule.keep(),rule.stock(),0,rule.split());
    }

    private static boolean canStage(List<Path> paths,int sets,boolean blocking){
        BitSet reserved=new BitSet();
        for(Path p:paths){
            int qty=sets*p.need.count();
            if(!p.readySource()||!p.readySink()||qty>(p.item()?4096:64000))return false;
            if(p.item()){
                ItemStack key=p.need.item();
                if(blocking&&ItemPort.stock(p.sinkItem,key,p.b)!=0)return false;
                if(ItemPort.available(p.sourceItem,key,entire(p.a),qty)<qty ||
                   ItemPort.capacity(p.sinkItem,key,entire(p.b),qty)<qty)return false;
                if(!previewItems(p,key,qty,reserved))return false;
            }else{
                NBTTagCompound key=p.need.parcel(qty);
                if(blocking&&p.sinkFluid.stock(key)!=0)return false;
                if(BulkPort.available(p.sourceFluid,key,entire(p.a),qty)<qty
                        || BulkPort.capacity(p.sinkFluid,key,entire(p.b),qty)<qty
                        || p.sourceFluid.exactPreview(key,qty)<qty ||p.sinkFluid.space(key,qty)<qty)return false;
            }
        }
        return true;
    }

    private static boolean previewItems(Path p,ItemStack key,int qty,BitSet reserved){
        boolean aeSrc=p.source.ae&&p.sourceItem instanceof AeBridge,aeDst=p.sink.ae&&p.sinkItem instanceof AeBridge;
        int took=0;
        if(aeSrc){
            if(ItemPort.slots(p.sourceItem,p.a).length==0)return false;
            took=((AeBridge)p.sourceItem).previewWhole(key,qty,false);
        }else for(int slot:ItemPort.slots(p.sourceItem,p.a)){
            int want=Math.min(key.getMaxStackSize(),qty-took);
            if(want<=0)break;
            ItemStack candidate=p.sourceItem.extractItem(slot,want,true);
            if(ItemPort.equal(key,candidate))took+=Math.min(want,candidate.getCount());
        }
        if(took<qty)return false;
        if(aeDst)return ItemPort.slots(p.sinkItem,p.b).length>0
                &&((AeBridge)p.sinkItem).previewWhole(key,qty,true)>=qty;
        int would=0;
        for(int slot:ItemPort.slots(p.sinkItem,p.b)){
            if(!aeDst&&reserved.get(slot))continue;
            int amount=Math.min(key.getMaxStackSize(),qty-would);
            if(amount<=0)break;
            ItemStack rest=p.sinkItem.insertItem(slot,ItemPort.stackOf(key,amount),true);
            int n=ItemPort.accepted(key,amount,rest);
            if(n>0){
                if(!aeDst)reserved.set(slot);
                would+=n;
            }
        }
        return would==qty; // No native capacity assumption when the API cannot prove the whole set.
    }

    private static void arm(Path p,RecipeLedger journal){journal.armed=true;p.source.save();}
    private static void ack(Path p,RecipeLedger journal,int index,int amount,boolean intake){
        if(amount>0)p.source.recipeProgress();
        if(intake)journal.gathered[index]+=amount;else journal.shipped[index]+=amount;
        journal.armed=false;p.source.save();
    }

    private static int wantedCollect(Path p,int limit,RecipeLedger journal,int index){
        if(limit<=0||!p.readySource()||!p.readySink())return 0;
        if(p.item()){
            ItemStack key=p.need.item();
            int goal=ItemPort.available(p.sourceItem,key,p.a,limit),total=0;
            int[] slots=ItemPort.slots(p.sourceItem,p.a);
            if(goal<=0||slots.length==0)return 0;
            if(p.source.ae&&p.sourceItem instanceof AeBridge bridge){
                int preview=bridge.previewWhole(key,goal,false);
                if(preview<=0||!p.readySource()||!p.readySink())return 0;
                arm(p,journal);
                int received=bridge.commitWhole(key,preview,false);
                ack(p,journal,index,received,true);
                return received;
            }
            for(int slot:slots){
                int want=Math.min(key.getMaxStackSize(),goal-total);
                if(want<=0||!p.readySource()||!p.readySink())break;
                ItemStack peek=p.sourceItem.extractItem(slot,want,true);
                if(!ItemPort.equal(key,peek)||peek.getCount()>want)continue;
                arm(p,journal);
                ItemStack real=p.sourceItem.extractItem(slot,peek.getCount(),false);
                if(!real.isEmpty()&&(!ItemPort.equal(key,real)||real.getCount()>peek.getCount())){
                    p.source.quarantine(real);throw new IllegalStateException("recipe source changed its key");
                }
                int got=ItemPort.countOf(real);ack(p,journal,index,got,true);total+=got;
            }
            return total;
        }
        NBTTagCompound key=p.need.parcel(limit);
        int want=BulkPort.available(p.sourceFluid,key,p.a,limit);
        if(want<=0||p.sourceFluid.exactPreview(key,want)<=0)return 0;
        arm(p,journal);
        NBTTagCompound real=p.sourceFluid.takeExact(key,want);
        int got=p.sourceFluid.count(real);
        if(got>0&&!p.sourceFluid.matches(key,real)){
            p.source.quarantine(real);throw new IllegalStateException("recipe source changed its fluid key");
        }
        ack(p,journal,index,got,true);return got;
    }

    private static int deliver(Path p,int limit,RecipeLedger journal,int index){
        if(limit<=0||!p.readySink())return 0;
        if(p.item()){
            ItemStack key=p.need.item();
            int goal=ItemPort.capacity(p.sinkItem,key,p.b,limit),actual=0;
            int[] slots=ItemPort.slots(p.sinkItem,p.b);
            if(goal<=0||slots.length==0)return 0;
            if(p.sink.ae&&p.sinkItem instanceof AeBridge bridge){
                arm(p,journal);
                int sent=bridge.commitWhole(key,goal,true);
                ack(p,journal,index,sent,false);
                return sent;
            }
            int[] ordered=ItemPort.insertionOrder(p.sinkItem,key,slots);
            for(int i=0;i<ordered.length;i++){
                int left=goal-actual;
                int amount=Math.min(key.getMaxStackSize(),p.b.split()?(left+ordered.length-i-1)/(ordered.length-i):left);
                if(amount<=0||!p.readySink())break;
                arm(p,journal);
                ItemStack rest=p.sinkItem.insertItem(ordered[i],ItemPort.stackOf(key,amount),false);
                int moved=ItemPort.accepted(key,amount,rest);
                ack(p,journal,index,moved,false);actual+=moved;
            }
            return actual;
        }
        NBTTagCompound parcel=p.need.parcel(limit);
        int goal=BulkPort.capacity(p.sinkFluid,parcel,p.b,limit);
        if(goal<=0)return 0;
        arm(p,journal);
        NBTTagCompound residue=p.sinkFluid.send(parcel,goal);
        int laid=limit-p.sinkFluid.count(residue);
        if(laid<0||laid>goal||(!residue.isEmpty()&&!p.sinkFluid.matches(parcel,residue)))
            throw new IllegalStateException("recipe receiver mutated parcel");
        ack(p,journal,index,laid,false);return laid;
    }
}
