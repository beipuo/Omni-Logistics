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
    private static final int[][] ranges=new int[REASONABLE_SLOTS+1][];
    private static final int[] EMPTY_SLOTS=new int[0];

    // Shared read-only iteration order. No capability or stack lives beyond an operation.
    private static int[] sequential(int size){
        int n=Math.min(size,REASONABLE_SLOTS);
        if(ranges[n]==null){
            int[] ids=new int[n];
            for(int i=0;i<n;i++)ids[i]=i;
            ranges[n]=ids;
        }
        return ranges[n];
    }
    private final Relay from,to;
    private final TileEntity sourceTile,destTile;
    private final IItemHandler src;
    private ItemStack selected=ItemStack.EMPTY;
    private int selectedOffset;
    private final Window window;

    /** Main-thread view used only during a single export, cleared before returning to the wheel. */
    static final class Sweep {
        private TileEntity tile;
        private IItemHandler handler;
        private boolean absent;
        final Window window=new Window();

        IItemHandler source(Relay relay,TileEntity current){
            if(current==null)return null;
            if(tile!=current){
                tile=current;
                if(relay.ae&&relay.sample.isEmpty())relay.cursor=0;
                handler=relay.endpoint(current);
                absent=handler==null||handler.getSlots()==0;
            }
            return handler;
        }
        boolean absent(){return absent;}
        void clear(){
            tile=null;handler=null;absent=false;window.reset();
        }
    }

    /** A preflight can cover several legal stacks. Only one stack is ever in escrow. */
    static final class Window {
        ItemStack key=ItemStack.EMPTY;
        int remaining;
        boolean limited;
        int origin;
        final ItemStack[] rejected=new ItemStack[8];
        final SlotPage sourceSlots=new SlotPage(),destSlots=new SlotPage();
        final InsertOrder insertion=new InsertOrder();
        boolean seen(ItemStack key,int count){
            for(int i=0;i<count;i++)if(equal(key,rejected[i]))return true;
            return false;
        }
        void reset(){
            key=ItemStack.EMPTY;remaining=origin=0;limited=false;
            Arrays.fill(rejected,null);
            insertion.reset();
        }
        void accept(int moved){remaining=Math.max(0,remaining-moved);}
    }

    /** Stable order within the allowed slots. Defer empty slots until every existing stack
     * has had a chance to accept the item. Only slot numbers survive the simulation. */
    static final class InsertOrder {
        private int[] slots=EMPTY_SLOTS,ordered=EMPTY_SLOTS;
        private int scan,matches,empty,rotation;
        private boolean direct;
        private ItemStack key=ItemStack.EMPTY;

        void begin(int[] allowed,boolean split,int cursor,ItemStack sample){
            slots=allowed;
            key=sample.copy();
            scan=matches=empty=0;
            direct=split||slots.length<=1;
            rotation=split&&slots.length>0?Math.floorMod(cursor,slots.length):0;
            if(!direct&&ordered.length<slots.length)ordered=new int[slots.length];
        }

        void reset(){slots=EMPTY_SLOTS;ordered=EMPTY_SLOTS;key=ItemStack.EMPTY;scan=matches=empty=0;}

        boolean covers(int[] allowed,ItemStack sample){
            return Arrays.equals(slots,allowed)&&equal(key,sample);
        }

        int slot(IItemHandler dst,ItemStack key,int index){
            if(index>=slots.length)return -1;
            if(direct)return slots[(rotation+index)%slots.length];
            // Grow the two queues from opposite ends. An early match avoids scanning the rest.
            while(index>=matches&&scan<slots.length){
                int slot=slots[scan++];
                ItemStack current=dst.getStackInSlot(slot);
                if(current.isEmpty())ordered[slots.length-1-empty++]=slot;
                else if(equal(key,current)&&current.getCount()<dst.getSlotLimit(slot))ordered[matches++]=slot;
            }
            if(index<matches)return ordered[index];
            int offset=index-matches;
            return offset<empty?ordered[slots.length-1-offset]:-1;
        }
    }

    /** Large unsided inventories must not permanently hide everything beyond slot 511. */
    private static final class SlotPage {
        private int[] page;
        private int start=-1,total;
        int[] view(IItemHandler h,RouteFilter.Target rule,int cursor){
            int size=h.getSlots();
            if(!rule.unrestricted()||size<=REASONABLE_SLOTS)return slots(h,rule);
            int base=Math.floorMod(cursor,size)/REASONABLE_SLOTS*REASONABLE_SLOTS;
            if(start!=base||size!=total){
                start=base;total=size;
                int length=Math.min(REASONABLE_SLOTS,size-base);
                if(page==null||page.length!=length)page=new int[length];
                for(int i=0;i<length;i++)page[i]=base+i;
            }
            return page;
        }
    }

    ItemPort(Relay from,Relay to,TileEntity sourceTile,TileEntity destTile,IItemHandler src,Window window) {
        this.window=window;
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
        if(port==null)return EMPTY_SLOTS;
        int size=Math.max(0,port.getSlots());
        if(t.unrestricted())return sequential(size);
        if(Loader.isModLoaded("ae2")&&AeBridge.virtualCatalogue(port))return EMPTY_SLOTS;
        int[] explicit=t.slots();
        int n=0;
        for(int slot:explicit)if(slot<size)explicit[n++]=slot;
        return n==explicit.length?explicit:Arrays.copyOf(explicit,n);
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
    private RouteFilter.Target sourceRule(ItemStack item){return from.lane.bank.target(item);}
    private RouteFilter.Target destRule(ItemStack item){return to.lane.bank.target(item);}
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
        if(window.remaining>0){
            int n=Math.min(Math.min(window.remaining,cap),window.key.getMaxStackSize());
            selectedOffset=window.origin;
            selected=stackOf(window.key,n);
            return selected;
        }
        int size=Math.max(0,src.getSlots());
        boolean paged=from.ae&&AeBridge.virtualCatalogue(src);
        int rejected=0;
        boolean offered=false;
        for(int i=0;i<Math.min(size,64)&&rejected<window.rejected.length;i++){
            int ordinal=Math.floorMod(from.cursor++,size);
            if(paged)from.nativeCursor++;
            ItemStack sample=src.getStackInSlot(ordinal);
            if(sample.isEmpty()||!from.matches(sample))continue;
            offered=true;
            if(!to.matches(sample)||window.seen(sample,rejected))continue;
            RouteFilter.Target rule=sourceRule(sample);
            int[] slots=window.sourceSlots.view(src,rule,ordinal);
            if(!rule.unrestricted()){
                boolean included=false;
                for(int slot:slots)if(slot==ordinal){included=true;break;}
                if(!included)continue;
            }
            window.rejected[rejected++]=sample;
            int max=available(src,sample,rule,cap);
            int minimum=Math.max(1,from.batch());
            if(max<minimum)continue;
            selectedOffset=window.origin=ordinal;
            int stackSize=sample.getMaxStackSize();
            int goal=Math.min(max,Math.max(minimum,(int)Math.min((long)stackSize*36,Integer.MAX_VALUE)));
            int found=0;
            if(from.ae){
                var exact=from.endpointFor(sourceTile,from.accessFace(),sample);
                if(exact instanceof AeBridge ae)found=ae.previewWhole(sample,goal,false);
            }else{
                int first=rule.unrestricted()?ordinal-slots[0]:0;
                for(int j=0;j<slots.length;j++){
                    int s=slots[(first+j)%slots.length];
                    if(s!=ordinal&&!equal(sample,src.getStackInSlot(s)))continue;
                    int ask=Math.min(stackSize,goal-found);
                    ItemStack peek=src.extractItem(s,ask,true);
                    if(equal(sample,peek))found+=Math.min(count(peek),ask);
                    if(found>=goal)break;
                }
            }
            if(found<minimum)continue;
            int room=space(sample,found);
            if(room<minimum)continue;
            var target=destRule(sample);
            window.limited=rule.limit()>0||target.limit()>0;
            window.remaining=room;
            window.key=sample.copy();
            selected=stackOf(sample,Math.min(room,stackSize));
            ready=true;
            return selected;
        }
        if(!offered&&size<=64&&src==from.sweep.handler)from.sweep.absent=true;
        return ItemStack.EMPTY;
    }

    private boolean ready;
    @Override public int space(ItemStack offer,int amount){
        if(ready&&offer==selected)return Math.min(amount,window.remaining);
        if(!allowed(offer))return 0;
        IItemHandler dst=dest(offer);
        if(dst==null)return 0;
        RouteFilter.Target rule=destRule(offer);
        int room=capacity(dst,offer,rule,amount),accepted=0;
        int[] indices=window.destSlots.view(dst,rule,to.cursor);
        var order=window.insertion;
        if(window.remaining==0||rule.split()||!order.covers(indices,offer))order.begin(indices,rule.split(),to.cursor,offer);
        if(to.ae&&dst instanceof AeBridge ae)return indices.length==0?0:ae.previewWhole(offer,room,true);
        for(int i=0;i<indices.length&&accepted<room;i++){
            int slot=order.slot(dst,offer,i);
            if(slot<0)break;
            int offerCount=Math.min(offer.getMaxStackSize(),room-accepted);
            if(offerCount<=0)break;
            ItemStack rest=dst.insertItem(slot,stackOf(offer,offerCount),true);
            accepted+=accepted(offer,offerCount,rest);
        }
        if((accepted==0||selected.isEmpty()&&from.pending.isEmpty()&&accepted<from.batch())
                &&rule.unrestricted()&&dst.getSlots()>REASONABLE_SLOTS)
            to.cursor=indices[indices.length-1]+1>=dst.getSlots()?0:indices[indices.length-1]+1;
        return accepted;
    }

    @Override public ItemStack take(int limit){
        if(selected.isEmpty()||!from.live()||!to.live()||from.targetTile()!=sourceTile||to.targetTile()!=destTile)return ItemStack.EMPTY;
        RouteFilter.Target rule=sourceRule(selected);
        int available=available(src,selected,rule,limit),done=0;
        int[] list=window.sourceSlots.view(src,rule,selectedOffset);
        int start=0;
        if(rule.unrestricted()&&list.length>0)start=Math.floorMod(selectedOffset-list[0],list.length);
        else for(int i=0;i<list.length;i++)if(list[i]==selectedOffset){start=i;break;}
        for(int i=0;i<list.length&&done<available;i++){
            int slot=list[(start+i)%list.length],want=available-done;
            if(!from.ae&&!equal(selected,src.getStackInSlot(slot)))continue;
            if(from.targetTile()!=sourceTile||to.targetTile()!=destTile)break;
            ItemStack actual=extract(src,slot,selected,want);
            if(actual.isEmpty())continue;
            if(!equal(selected,actual)||actual.getCount()>want){
                from.quarantine(actual);throw new IllegalStateException("Unexpected extracted item");
            }
            window.origin=slot;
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

    /** LN-style insertion order. Existing compatible stacks are always offered before
     * empty slots. The returned array only contains the caller's allowed slot numbers. */
    static int[] insertionOrder(IItemHandler dst,ItemStack key,int[] allowed){
        int[] result=new int[allowed.length];int n=0;
        for(int pass=0;pass<2;pass++)for(int slot:allowed){
            ItemStack current=dst.getStackInSlot(slot);
            if(pass==0){
                int limit=Math.min(key.getMaxStackSize(),dst.getSlotLimit(slot));
                if(current.isEmpty()||!equal(key,current)||current.getCount()>=limit)continue;
            }else if(!current.isEmpty())continue;
            result[n++]=slot;
        }
        return n==result.length?result:Arrays.copyOf(result,n);
    }

    @Override public ItemStack send(ItemStack item){
        if(!from.live()||!allowed(item))return item;
        IItemHandler dst=dest(item);
        if(dst==null)return item;
        RouteFilter.Target rule=destRule(item);
        int left=count(item),room=capacity(dst,item,rule,left);
        int[] list=window.destSlots.view(dst,rule,to.cursor);
        var order=window.insertion;
        if(rule.split()||!order.covers(list,item))order.begin(list,rule.split(),to.cursor,item);
        for(int i=0;i<list.length&&room>0;i++){
            int want=rule.split()?(room+list.length-i-1)/(list.length-i):room;
            int slot=order.slot(dst,item,i);
            if(slot<0||to.targetTile()!=destTile)break;
            int moved=accepted(item,want,dst.insertItem(slot,stackOf(item,want),false));
            room-=moved;left-=moved;
            if(moved>0)retain(stackOf(item,left));
        }
        return stackOf(item,left);
    }

    @Override public void retain(ItemStack item){from.pending=item;from.save();}
}
