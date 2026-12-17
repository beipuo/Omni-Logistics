package dev.jiuqian.omni;

import java.util.*;
import dev.jiuqian.omni.integration.ae2s.AeBridge;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.fml.common.Loader;

/** Simulate before committing, recheck stock and acknowledge each real partial write. */
final class ItemPort implements Dispatch.Port<ItemStack> {
    static final int REASONABLE_SLOTS=512;
    private final Relay from,to;
    private final TileEntity sourceTile,destTile;
    private final IItemHandler src;
    private ItemStack selected=ItemStack.EMPTY;
    private int selectedOffset;

    ItemPort(Relay from,Relay to,TileEntity sourceTile,TileEntity destTile,IItemHandler src) {
        this.from=from;this.to=to;this.sourceTile=sourceTile;this.destTile=destTile;this.src=src;
    }

    static int countOf(ItemStack stack) {return stack.isEmpty()?0:stack.getCount();}
    @Override public int count(ItemStack stack){return countOf(stack);}
    static boolean equal(ItemStack a,ItemStack b) {
        return !a.isEmpty()&&!b.isEmpty()&&ItemStack.areItemsEqual(a,b)&&ItemStack.areItemStackTagsEqual(a,b)&&a.areCapsCompatible(b);
    }
    @Override public boolean matches(ItemStack a,ItemStack b){return equal(a,b);}
    static ItemStack stackOf(ItemStack sample,int amount){
        if(amount<=0)return ItemStack.EMPTY;
        ItemStack s=sample.copy();s.setCount(amount);return s;
    }
    static int limit(int current,int limit){return limit<=0?current:Math.min(current,limit);}

    static int[] slots(IItemHandler port,RouteFilter.Target t) {
        if(port==null)return new int[0];
        int size=Math.max(0,port.getSlots());
        int[] explicit=t.slots();
        if(explicit.length>0&&Loader.isModLoaded("ae2")&&AeBridge.virtualCatalogue(port))return new int[0];
        if(explicit.length==0)return java.util.stream.IntStream.range(0,Math.min(size,REASONABLE_SLOTS)).toArray();
        return Arrays.stream(explicit).filter(i->i>=0&&i<size).distinct().toArray();
    }

    static int stock(IItemHandler port,ItemStack key,RouteFilter.Target options){
        if(port==null)return -1;
        if(Loader.isModLoaded("ae2")&&port instanceof AeBridge ae) {
            int[] s=options.slots();
            if(s.length>0&&Arrays.stream(s).noneMatch(i->i==0))return 0;
            return ae.stock(key);
        }
        int nativeCount=Loader.isModLoaded("ae2")?AeBridge.nativeStock(port,key,options.slots().length==0):-2;
        if(nativeCount!=-2)return nativeCount;
        if(options.slots().length==0&&port.getSlots()>REASONABLE_SLOTS)return -1;
        long count=0;
        for(int slot:slots(port,options)){
            ItemStack current=port.getStackInSlot(slot);
            if(equal(key,current))count+=current.getCount();
        }
        return (int)Math.min(Integer.MAX_VALUE,count);
    }

    static int available(IItemHandler src,ItemStack key,RouteFilter.Target t,int max){
        max=limit(max,t.limit());
        if(t.keep()>0){
            int total=stock(src,key,t);
            if(total<0)return 0;
            max=Math.min(max,Math.max(0,total-t.keep()));
        }
        return max;
    }
    static int capacity(IItemHandler dst,ItemStack key,RouteFilter.Target t,int max){
        max=limit(max,t.limit());
        if(t.stock()>=0){
            int total=stock(dst,key,t);
            if(total<0)return 0;
            max=Math.min(max,Math.max(0,t.stock()-total));
        }
        return max;
    }
    private RouteFilter.Target sourceRule(ItemStack item){return from.lane==null?RouteFilter.Target.DEFAULT:from.lane.bank.target(item);}
    private RouteFilter.Target destRule(ItemStack item){return to.lane==null?RouteFilter.Target.DEFAULT:to.lane.bank.target(item);}
    static RouteFilter.Target fallbackFace(RouteFilter.Target preferred,RouteFilter.Target fallback){
        return preferred.face()>=0||fallback.face()<0?preferred:new RouteFilter.Target(fallback.face(),preferred.slots(),
                preferred.keep(),preferred.stock(),preferred.limit(),preferred.split());
    }
    static EnumFacing receiving(Relay relay,RouteFilter.Target opts){return opts.face()<0?relay.accessFace():EnumFacing.byIndex(opts.face());}
    private IItemHandler dest(ItemStack item){
        if(!to.live()||to.targetTile()!=destTile)return null;
        IItemHandler dst=to.endpointFor(destTile,receiving(to,fallbackFace(destRule(item),sourceRule(item))),item);
        if(dst==null||dst==src||(src!=null&&from.ae&&to.ae&&AeBridge.sameGrid(src,dst)))return null;
        return dst;
    }
    private boolean allowed(ItemStack item){return !item.isEmpty()&&from.matches(item)&&to.matches(item);}

    @Override public ItemStack peek(int cap) {
        if(src==null)return ItemStack.EMPTY;
        int size=Math.min(Math.max(0,src.getSlots()),REASONABLE_SLOTS);
        List<ItemStack> candidates=new ArrayList<>();
        for(int i=0;i<Math.min(size,64)&&candidates.size()<8;i++){
            int ordinal=Math.floorMod(from.cursor++,size);
            ItemStack sample=src.extractItem(ordinal,Math.max(1,Math.min(cap,64)),true);
            if(!allowed(sample)||candidates.stream().anyMatch(s->equal(s,sample)))continue;
            candidates.add(sample.copy());
            RouteFilter.Target rule=sourceRule(sample);
            int[] slots=slots(src,rule);
            if(Arrays.stream(slots).noneMatch(s->s==ordinal))continue;
            int max=available(src,sample,rule,Math.min(cap,sample.getMaxStackSize()));
            if(max<=0)continue;
            int found=0;
            selectedOffset=ordinal;
            for(int s:slots){
                if(s!=ordinal&&!equal(sample,src.getStackInSlot(s)))continue;
                ItemStack peek=src.extractItem(s,max-found,true);
                if(equal(sample,peek))found+=Math.min(count(peek),max-found);
                if(found>=max)break;
            }
            if(found>0){
                ItemStack proposal=stackOf(sample,found);
                if(space(proposal,found)>0){selected=proposal;return proposal;}
            }
        }
        return ItemStack.EMPTY;
    }

    @Override public int space(ItemStack offer,int amount){
        if(!allowed(offer))return 0;
        IItemHandler dst=dest(offer);
        if(dst==null)return 0;
        RouteFilter.Target rule=destRule(offer);
        int room=capacity(dst,offer,rule,amount),accepted=0;
        for(int slot:slots(dst,rule)){
            int offerCount=room-accepted;
            if(offerCount<=0)break;
            ItemStack rest=dst.insertItem(slot,stackOf(offer,offerCount),true);
            accepted+=accepted(offer,offerCount,rest);
        }
        return accepted;
    }

    @Override public ItemStack take(int limit){
        if(selected.isEmpty()||!from.live()||!to.live()||from.targetTile()!=sourceTile||to.targetTile()!=destTile)return ItemStack.EMPTY;
        RouteFilter.Target rule=sourceRule(selected);
        int available=available(src,selected,rule,limit),done=0;
        int[] list=slots(src,rule);
        int start=0;
        for(int i=0;i<list.length;i++)if(list[i]==selectedOffset){start=i;break;}
        for(int i=0;i<list.length&&done<available;i++){
            if(from.targetTile()!=sourceTile||to.targetTile()!=destTile)break;
            int slot=list[(start+i)%list.length],want=available-done;
            ItemStack actual=extract(src,slot,selected,want);
            if(actual.isEmpty())continue;
            if(!equal(selected,actual)||actual.getCount()>want){
                from.quarantine(actual);throw new IllegalStateException("Unexpected extracted item");
            }
            done+=actual.getCount();
            retain(stackOf(selected,done));
        }
        return stackOf(selected,done);
    }

    static ItemStack extract(IItemHandler h,int slot,ItemStack key,int limit){
        if(limit<=0)return ItemStack.EMPTY;
        ItemStack pretend=h.extractItem(slot,limit,true);
        if(!equal(key,pretend)||pretend.getCount()>limit)return ItemStack.EMPTY;
        return h.extractItem(slot,Math.min(limit,pretend.getCount()),false);
    }

    static int accepted(ItemStack key,int attempted,ItemStack rest){
        if(!rest.isEmpty()&&(!equal(key,rest)||rest.getCount()>attempted))
            throw new IllegalStateException("Invalid item remainder");
        return attempted-countOf(rest);
    }

    @Override public ItemStack send(ItemStack item){
        if(!from.live()||!allowed(item))return item;
        IItemHandler dst=dest(item);
        if(dst==null)return item;
        RouteFilter.Target rule=destRule(item);
        int left=count(item),room=capacity(dst,item,rule,left);
        int[] list=slots(dst,rule);
        int start=list.length==0?0:Math.floorMod(to.cursor++,list.length);
        for(int i=0;i<list.length&&room>0;i++){
            if(to.targetTile()!=destTile)break;
            int want=rule.split()?(room+list.length-i-1)/(list.length-i):room;
            int slot=list[(start+i)%list.length];
            int moved=accepted(item,want,dst.insertItem(slot,stackOf(item,want),false));
            room-=moved;left-=moved;
            if(moved>0)retain(stackOf(item,left));
        }
        return stackOf(item,left);
    }

    @Override public void retain(ItemStack item){from.pending=item;from.save();}
}
