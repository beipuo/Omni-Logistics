package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ports.ResourcePort;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

/** Non-item freight retains its identity and amount until the destination acknowledges it. */
final class BulkPort implements Dispatch.Port<NBTTagCompound> {
    private final Relay source, sink;
    private final ResourcePort from, to;

    private BulkPort(Relay source, Relay sink, ResourcePort from, ResourcePort to) {
        this.source = source;
        this.sink = sink;
        this.from = from;
        this.to = to;
    }

    private static ResourcePort endpoint(Relay r) {
        TileEntity tile = r.targetTile();
        return tile == null ? null : ResourcePort.open(tile, r.accessFace(), r.owner, r.medium, r.ae, r.resource);
    }

    static int route(Relay source, Relay dest,int quota) {
        ResourcePort from = source.bulk.isEmpty() ? endpoint(source) : null;
        if (from == null && source.bulk.isEmpty()) return 0;
        ResourcePort to = endpoint(dest);
        if (to == null || ResourcePort.sameGrid(from, to)) return 0;
        return Dispatch.once(new BulkPort(source,dest,from,to),source.bulk,quota,source.batch());
    }

    private boolean allowed(NBTTagCompound offer) {
        if (count(offer) == 0 || !source.matches(offer) || !sink.matches(offer)) return false;
        return source.medium == ResourcePort.ENERGY || ((source.resource.isEmpty() || source.resource.equals(offer.getString("Id")))
                && (sink.resource.isEmpty() || sink.resource.equals(offer.getString("Id"))));
    }

    @Override public NBTTagCompound peek(int limit) {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        if (source.lane != null) ids.addAll(source.lane.bank.allowedIds(source.medium));
        if (sink.lane != null) ids.addAll(sink.lane.bank.allowedIds(source.medium));
        if (!source.resource.isEmpty()) ids.add(source.resource);
        if (!sink.resource.isEmpty()) ids.add(sink.resource);
        return from.peek(limit, offer -> allowed(offer) && to.space(offer,limit) > 0, java.util.List.copyOf(ids));
    }
    @Override public int space(NBTTagCompound offer, int limit) { return allowed(offer) ? to.space(offer,limit) : 0; }
    @Override public NBTTagCompound take(int limit) {
        return source.live() && sink.live() ? from.take(limit) : new NBTTagCompound();
    }
    @Override public NBTTagCompound send(NBTTagCompound offer) {
        if (!source.live() || !sink.live() || !allowed(offer)) return offer;
        NBTTagCompound rest = to.send(offer);
        if (!rest.isEmpty() && (count(rest) > count(offer) || !matches(offer,rest)))
            throw new IllegalStateException("Invalid freight remainder");
        return rest;
    }
    @Override public boolean matches(NBTTagCompound a, NBTTagCompound b) {
        return ResourcePort.sameParcelKey(source.medium,a,b);
    }
    @Override public int count(NBTTagCompound box) { return ResourcePort.parcelCount(source.medium,box); }
    @Override public void retain(NBTTagCompound box) { source.bulk = box.copy(); source.save(); }
}
