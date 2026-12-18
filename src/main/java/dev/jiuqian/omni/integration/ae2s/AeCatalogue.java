package dev.jiuqian.omni.integration.ae2s;

import ae2.api.networking.storage.IStorageService;
import ae2.api.stacks.AEFluidKey;
import ae2.api.stacks.AEItemKey;
import ae2.api.stacks.AEKey;
import ae2.api.storage.MEStorageChangeListener;
import ae2.api.storage.MEStorageMonitor;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import java.util.*;

/**
 * One server-thread discovery index per ME inventory, only for unfiltered reads.
 * Listeners never call back into storage. Only keys, not balances, grid nodes, borrowed
 * entries or iterators, survive dispatch. Every operation still requires a live handle.
 */
public final class AeCatalogue implements MEStorageChangeListener {
    private static final Map<MEStorageMonitor,AeCatalogue> catalogues=new WeakHashMap<>();
    private static long tick;
    private long touched,rebuiltAt=-20;
    private boolean rebuild=true;
    private final Set<AEKey> changed=new HashSet<>();
    private final Index items=new Index(), fluids=new Index();

    private AeCatalogue(){}

    private static final class Index {
        final List<AEKey> keys=new ArrayList<>();
        final Object2IntOpenHashMap<AEKey> positions=new Object2IntOpenHashMap<>();
        Index(){positions.defaultReturnValue(-1);}
        void clear(){keys.clear();positions.clear();}
        void update(AEKey key,boolean present){
            if(present){
                if(positions.putIfAbsent(key,keys.size())<0)keys.add(key);
                return;
            }
            int at=positions.removeInt(key);
            if(at<0)return;
            AEKey last=keys.removeLast();
            if(at<keys.size()){
                keys.set(at,last);
                positions.put(last,at);
            }
        }
    }

    private void update(AEKey key,long count){
        if(key instanceof AEItemKey)items.update(key,count>0);
        else if(key instanceof AEFluidKey)fluids.update(key,count>0);
    }

    static <T extends AEKey> List<T> page(IStorageService storage,Class<T> type,int offset,int limit){
        MEStorageMonitor monitor=storage.getInventory();
        AeCatalogue index=catalogues.get(monitor);
        if(index==null){
            index=new AeCatalogue();
            monitor.addListener(index,index);
            catalogues.put(monitor,index);
        }
        index.touched=tick;
        index.refresh(storage);
        List<AEKey> keys=type==AEItemKey.class?index.items.keys:index.fluids.keys;
        if(keys.isEmpty())return List.of();
        int count=Math.min(keys.size(),Math.clamp(limit,1,512));
        int start=Math.floorMod(offset,keys.size());
        var page=new ArrayList<T>(count);
        for(int i=0;i<count;i++)page.add(type.cast(keys.get((start+i)%keys.size())));
        return page;
    }

    private void refresh(IStorageService storage){
        // Structural invalidations can arrive for every operation on a non-monitor backing store.
        // Bound catalogue rebuilds independently of exact, powered operations and stock checks.
        if(rebuild?tick-rebuiltAt<20:changed.isEmpty())return;
        var cached=storage.getCachedInventory();
        if(rebuild){
            items.clear();fluids.clear();
            for(var entry:cached)if(entry.getLongValue()>0)update(entry.getKey(),entry.getLongValue());
            rebuild=false;
            rebuiltAt=tick;
        }else{
            for(AEKey key:changed)update(key,cached.get(key));
        }
        changed.clear();
    }

    @Override public boolean isValid(Object token){return this==token;}
    @Override public void onListUpdate(){rebuild=true;changed.clear();}
    @Override public void onStackChange(AEKey key,long delta){
        if(rebuild||delta==0||!(key instanceof AEItemKey||key instanceof AEFluidKey))return;
        if(changed.size()>=4096)onListUpdate();
        else changed.add(key);
    }

    public static void endTick(){
        if(++tick%40!=0||catalogues.isEmpty())return;
        var it=catalogues.entrySet().iterator();
        while(it.hasNext()){
            var e=it.next();
            if(tick-e.getValue().touched>240){
                e.getKey().removeListener(e.getValue());
                it.remove();
            }
        }
    }

    public static void reset(){
        catalogues.forEach(MEStorageMonitor::removeListener);
        catalogues.clear();
        tick=0;
    }
}
