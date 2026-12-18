package dev.jiuqian.omni;

import java.util.*;

/** Server-thread timing wheel. Only due exporters touch inventories. Empty routes have no timer. */
final class FreightScheduler {
    private static final int SIZE=256; // greater than the longest configured interval (200)
    private static final Relay[] heads=new Relay[SIZE];
    private static final Set<Route> changed=new LinkedHashSet<>();
    private static final Map<Key,Route> routes=new HashMap<>();
    private static long now;
    private FreightScheduler(){}

    record Key(UUID network,int channel,int medium){}
    static final class Route {
        final Key key;
        final Set<Relay> senders=new LinkedHashSet<>();
        final Set<Relay> receivers=new LinkedHashSet<>();
        List<Relay> ranked=List.of();
        Route(Key key){this.key=key;}
        void refresh(){
            ranked=receivers.stream().sorted(Comparator.comparingInt((Relay r)->r.lane.priority).reversed()).toList();
            for(int i=0;i<ranked.size();i++)ranked.get(i).rank=i;
            for(var sender:senders)sender.connectionsChanged();
        }
    }

    static Route join(Relay port,Key key){
        Route route=routes.computeIfAbsent(key,Route::new);
        if(port.source)route.senders.add(port);
        else if(route.receivers.add(port))changed.add(route);
        return route;
    }

    static void leave(Relay port){
        cancel(port);
        Route route=port.route;
        port.route=null;
        if(route==null)return;
        route.senders.remove(port);
        if(route.receivers.remove(port))changed.add(route);
        if(route.senders.isEmpty()&&route.receivers.isEmpty()){
            changed.remove(route);
            routes.remove(route.key);
        }
    }

    static void reset(){
        Arrays.fill(heads,null);
        changed.clear();routes.clear();now=0;
    }

    static long clock(){return now;}

    static void cancel(Relay r){
        if(r.bucket<0)return;
        if(r.prev!=null)r.prev.next=r.next;
        else heads[r.bucket]=r.next;
        if(r.next!=null)r.next.prev=r.prev;
        r.prev=r.next=null;r.bucket=-1;
    }

    static void schedule(Relay r,int delay){
        cancel(r);
        int slot=(int)(now+Math.clamp(delay,1,SIZE-1))&(SIZE-1);
        r.bucket=slot;
        r.next=heads[slot];
        if(r.next!=null)r.next.prev=r;
        heads[slot]=r;
    }

    static void tick(){
        // Coalesce a chunk load or a multi-node paste into one ordering pass per route.
        if(!changed.isEmpty()){
            for(Route route:changed)route.refresh();
            changed.clear();
        }
        int slot=(int)++now&(SIZE-1);
        while(heads[slot]!=null){
            Relay r=heads[slot];
            cancel(r);
            r.runDue(now);
        }
    }
}
