package dev.jiuqian.omni;

import java.util.*;
import dev.jiuqian.omni.integration.ports.ResourcePort;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

/** Non-item freight is reconciled using actual quantity and exact resource key. */
final class BulkPort implements Dispatch.Port<NBTTagCompound> {
    private final Relay source,sink;
    private final ResourcePort from;
    private NBTTagCompound selected=new NBTTagCompound();

    private BulkPort(Relay source,Relay sink,ResourcePort from){this.source=source;this.sink=sink;this.from=from;}

    static ResourcePort endpoint(Relay r,boolean incoming,RouteFilter.Target rule) {
        TileEntity tile=r.targetTile();
        if(tile==null)return null;
        ResourcePort handler=ResourcePort.open(tile,incoming?ItemPort.receiving(r,rule):r.accessFace(),r.owner,r.medium,r.ae,r.resource,
                !incoming&&r.ae?r.nativeCursor+=67:0);
        return handler==null?null:handler.restrictSlots(rule.slots());
    }
    static ResourcePort exactEndpoint(Relay r,boolean incoming,RouteFilter.Target rule,NBTTagCompound exact) {
        TileEntity tile=r.targetTile();
        String id=exact.getString("Id");
        if(tile==null||!r.resource.isEmpty()&&!r.resource.equals(id)||r.ae&&exact.hasKey("Tag"))return null;
        ResourcePort h=ResourcePort.open(tile,incoming?ItemPort.receiving(r,rule):r.accessFace(),r.owner,r.medium,r.ae,id);
        return h==null?null:h.restrictSlots(rule.slots());
    }
    private RouteFilter.Target rule(Relay r,NBTTagCompound box){
        return r.lane==null?RouteFilter.Target.DEFAULT:r.lane.bank.target(r.medium,box);
    }
    private ResourcePort destination(NBTTagCompound box){
        RouteFilter.Target receiver=ItemPort.fallbackFace(rule(sink,box),rule(source,box));
        ResourcePort h=sink.ae?exactEndpoint(sink,true,receiver,box):endpoint(sink,true,receiver);
        return ResourcePort.sameGrid(from,h)?null:h;
    }
    static int route(Relay source,Relay dest,int quota) {
        ResourcePort from=source.bulk.isEmpty()?endpoint(source,false,RouteFilter.Target.DEFAULT):null;
        return from==null&&source.bulk.isEmpty()?0:Dispatch.once(new BulkPort(source,dest,from),source.bulk,quota,source.batch());
    }
    private boolean allowed(NBTTagCompound offer) {
        if(count(offer)==0||!source.matches(offer)||!sink.matches(offer))return false;
        return source.medium==ResourcePort.ENERGY||((source.resource.isEmpty()||source.resource.equals(offer.getString("Id")))
                &&(sink.resource.isEmpty()||sink.resource.equals(offer.getString("Id"))));
    }

    static int available(ResourcePort h,NBTTagCompound box,RouteFilter.Target rule,int max){
        max=ItemPort.limit(max,rule.limit());
        if(rule.keep()>0){
            int current=h.stock(box);
            if(current<0)return 0;
            max=Math.min(max,Math.max(0,current-rule.keep()));
        }
        return max;
    }
    static int capacity(ResourcePort h,NBTTagCompound box,RouteFilter.Target rule,int max){
        max=ItemPort.limit(max,rule.limit());
        if(rule.stock()>=0){
            int current=h.stock(box);
            if(current<0)return 0;
            max=Math.min(max,Math.max(0,rule.stock()-current));
        }
        return max;
    }

    @Override public NBTTagCompound peek(int limit){
        Set<String> ids=new LinkedHashSet<>();
        if(source.lane!=null)ids.addAll(source.lane.bank.allowedIds(source.medium));
        if(sink.lane!=null)ids.addAll(sink.lane.bank.allowedIds(source.medium));
        if(!source.resource.isEmpty())ids.add(source.resource);
        if(!sink.resource.isEmpty())ids.add(sink.resource);
        selected=from.peek(limit,offer->{
            if(!allowed(offer))return false;
            ResourcePort narrowed=from.restrictSlots(rule(source,offer).slots());
            return narrowed!=null&&available(narrowed,offer,rule(source,offer),limit)>0&&space(offer,limit)>0;
        },List.copyOf(ids));
        return selected;
    }
    @Override public int space(NBTTagCompound offer,int limit){
        if(!allowed(offer))return 0;
        ResourcePort to=destination(offer);
        if(to==null)return 0;
        if(source.bulk.isEmpty()&&from!=null){
            ResourcePort selectedFrom=from.restrictSlots(rule(source,offer).slots());
            if(selectedFrom==null)return 0;
            limit=Math.min(limit,available(selectedFrom,offer,rule(source,offer),limit));
            limit=Math.min(limit,selectedFrom.exactPreview(offer,limit));
        }
        return to.space(offer,capacity(to,offer,rule(sink,offer),limit));
    }
    @Override public NBTTagCompound take(int limit){
        if(!source.live()||!sink.live()||selected.isEmpty())return new NBTTagCompound();
        ResourcePort h=from.restrictSlots(rule(source,selected).slots());
        if(h==null)return new NBTTagCompound();
        return h.takeExact(selected,available(h,selected,rule(source,selected),limit));
    }
    @Override public NBTTagCompound send(NBTTagCompound offer){
        if(!source.live()||!sink.live()||!allowed(offer))return offer;
        ResourcePort to=destination(offer);
        if(to==null)return offer;
        NBTTagCompound rest=to.send(offer,capacity(to,offer,rule(sink,offer),count(offer)));
        if(!rest.isEmpty()&&(count(rest)>count(offer)||!matches(offer,rest)))
            throw new IllegalStateException("Invalid freight remainder");
        return rest;
    }
    @Override public boolean matches(NBTTagCompound a,NBTTagCompound b){return ResourcePort.sameParcelKey(source.medium,a,b);}
    @Override public int count(NBTTagCompound n){return ResourcePort.parcelCount(source.medium,n);}
    @Override public void retain(NBTTagCompound box){source.bulk=box.copy();source.save();}
}
