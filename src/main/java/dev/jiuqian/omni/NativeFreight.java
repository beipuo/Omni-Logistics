package dev.jiuqian.omni;

import ae2.api.stacks.AEFluidKey;
import ae2.api.stacks.AEItemKey;
import ae2.api.stacks.AEKey;
import dev.jiuqian.omni.integration.ae2s.AeNetwork;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.util.List;

/** Powered ME-to-ME hand-off. Only loaded on servers with Supergiant. */
final class NativeFreight {
    private static final int PAGE=64;

    private TileEntity src,dst;
    private AeNetwork from,receiver;
    private EnumFacing lastFace;
    private List<? extends AEKey> page=List.of();
    private boolean discovery;
    private int next;

    boolean more(){return next<page.size();}

    /** A candidate page usually targets one face. Actual reads/writes still recheck its grid. */
    private AeNetwork receiver(Relay port,TileEntity tile,RouteFilter.Target rule){
        EnumFacing face=ItemPort.receiving(port,rule);
        if(lastFace!=face){
            lastFace=face;
            receiver=AeNetwork.open(tile,face,port.owner);
        }
        return receiver;
    }

    private record Parcel(AEKey key,ItemStack item,NBTTagCompound fluid){
        boolean matches(Relay port){
            return port.medium==0?port.matches(item):port.matches(fluid);
        }
        RouteFilter.Target rule(Relay port){
            return port.medium==0?port.lane.bank.target(item):port.lane.bank.target(port.medium,fluid);
        }
        void retain(Relay source,long count){
            source.nativeAmount=count;
            if(source.medium==0)source.pending=count==0?ItemStack.EMPTY:item;
            else source.bulk=count==0?null:fluid;
            source.save();
        }
    }

    private static Parcel parcel(AEKey key){
        if(key instanceof AEItemKey item){
            ItemStack sample=item.toStack(1);
            if(sample.isEmpty()||!key.equals(AEItemKey.of(sample)))return null;
            return new Parcel(key,sample,null);
        }
        if(!(key instanceof AEFluidKey fluid))return null;
        FluidStack sample=fluid.toStack(1);
        String id=FluidRegistry.getFluidName(sample);
        if(id==null||sample.tag!=null||!key.equals(AEFluidKey.of(sample)))return null;
        var box=new NBTTagCompound();
        box.setInteger("Type",1);
        box.setInteger("Amount",1);
        box.setString("Id",id);
        return new Parcel(key,ItemStack.EMPTY,box);
    }

    private static AEKey fluidKey(String name){
        var fluid=FluidRegistry.getFluid(name);
        return fluid==null||!name.equals(FluidRegistry.getFluidName(fluid))?null:AEFluidKey.of(new FluidStack(fluid,1));
    }

    private static Parcel held(Relay source){
        if(source.medium==0){
            Parcel p=parcel(AEItemKey.of(source.pending));
            return p!=null&&ItemPort.equal(source.pending,p.item)?p:null;
        }
        return source.bulk.hasKey("Tag")?null:parcel(fluidKey(source.bulk.getString("Id")));
    }

    private List<? extends AEKey> candidates(Relay a,Relay b,AeNetwork source){
        if(a.medium==0){
            ItemStack exact=a.sample.isEmpty()?b.sample:a.sample;
            if(exact.isEmpty()){
                discovery=true;
                return source.keys(AEItemKey.class,a.nativeCursor,PAGE);
            }
            AEItemKey key=AEItemKey.of(exact);
            return key!=null&&ItemPort.equal(exact,key.toStack(1))?List.of(key):List.of();
        }
        String name=a.resource.isEmpty()?b.resource:a.resource;
        if(name.isEmpty()){
            discovery=true;
            return source.keys(AEFluidKey.class,a.nativeCursor,PAGE);
        }
        AEKey key=fluidKey(name);
        return key==null?List.of():List.of(key);
    }

    // An exact ME key has only the virtual slot 0.
    private static boolean usable(RouteFilter.Target rule){
        if(rule.unrestricted())return true;
        for(int slot:rule.slots())if(slot==0)return true;
        return false;
    }

    private static long space(AeNetwork sink,AEKey key,RouteFilter.Target rule,long limit){
        if(rule.limit()>0)limit=Math.min(limit,rule.limit());
        if(rule.stock()<0)return limit;
        long stored=sink.stockLong(key);
        return stored<0?0:Math.min(limit,Math.max(0,rule.stock()-stored));
    }

    /** One acknowledged key per call, one discovery page per recipient. */
    long route(Relay a,Relay b,long limit){
        if(from==null){
            src=a.targetTile();dst=b.targetTile();
            if(src==null||dst==null||src==dst)return 0;
            from=AeNetwork.open(src,a.accessFace(),a.owner);
            if(from==null)return 0;
            if(!a.hasCargo())page=candidates(a,b,from);
        }
        if(a.hasCargo())return move(a,b,held(a),limit);
        while(more()){
            var key=page.get(next++);
            if(discovery)a.nativeCursor++;
            long moved=move(a,b,parcel(key),limit);
            if(moved==Long.MAX_VALUE){
                // A creative source may still have stock past the native long boundary.
                next--;
                if(discovery)a.nativeCursor--;
            }
            if(moved>0||a.hasCargo())return moved;
        }
        return 0;
    }

    private long move(Relay a,Relay b,Parcel p,long limit){
        if(p==null||!p.matches(a)||!p.matches(b))return 0;
        var left=p.rule(a);
        var right=ItemPort.fallbackFace(p.rule(b),left);
        if(!usable(left)||!usable(right))return 0;
        var to=receiver(b,dst,right);
        if(to==null||to.storageIdentity()==from.storageIdentity())return 0;
        boolean fresh=!a.hasCargo();
        if(left.limit()>0)limit=Math.min(limit,left.limit());
        if(fresh&&left.keep()>0){
            long stock=from.stockLong(p.key);
            if(stock<=left.keep())return 0;
            limit=Math.min(limit,stock-left.keep());
        }
        if(!fresh)limit=Math.min(limit,a.quantity());
        long ask=space(to,p.key,right,limit);
        if(fresh)ask=from.transfer(p.key,ask,false,true);
        long room=to.transfer(p.key,ask,true,true);
        if(room<=0||fresh&&room<a.batch()||a.targetTile()!=src||b.targetTile()!=dst)return 0;
        if(fresh){
            long got=from.transfer(p.key,room,false,false);
            if(got==0)return 0;
            p.retain(a,got);
            room=got;
        }
        if(!a.live()||!b.live()||a.targetTile()!=src||b.targetTile()!=dst)return 0;
        long moved=to.transfer(p.key,space(to,p.key,right,room),true,false);
        if(moved>0)p.retain(a,a.quantity()-moved);
        return moved;
    }

    static boolean restore(Relay source,TileEntity host){
        var network=AeNetwork.open(host,source.accessFace(),source.owner);
        Parcel p=held(source);
        if(p==null||network==null||!usable(p.rule(source)))return false;
        long request=Math.min(source.nativeAmount,Policy.nativeSlice(source.lane.budget(source.medium)));
        long accepted=network.transfer(p.key,request,true,false);
        if(accepted>0)p.retain(source,source.nativeAmount-accepted);
        return accepted>0;
    }
}
