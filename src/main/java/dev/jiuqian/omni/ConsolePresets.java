package dev.jiuqian.omni;

import java.util.*;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.*;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.DimensionManager;

/** Owner-scoped channel blueprints. Bindings are opt-in, not grants of access. */
public final class ConsolePresets extends WorldSavedData {
    private static final String KEY="omnilogistics_console_presets_v1";
    private static final String PREFIX="OMNI-P1.";
    static final int CODE_LIMIT=28000;
    private static final int MAX_PRESETS=32, MAX_RULES=64;
    private static final UUID ZERO=new UUID(0,0);
    private static final Set<String> INTS=Set.of("Media","Face","Delay","Signal","Mode","Priority","Native",
            "Batch0","Batch1","Batch2","Batch3");
    private static final Set<String> FLAGS=Set.of("On","Send","Across");
    private record Key(UUID owner,String name) {}
    private record Group(UUID owner,UUID net,String label) {}
    private record Stamp(Group group,Key key,long revision) {}
    private record Preset(long revision,String code,NBTTagCompound[] lanes) {}
    record Option(String name,String description) {}
    private final Map<Key,Preset> presets=new HashMap<>();
    private final Map<Group,Key> groups=new HashMap<>();
    private final Map<Matrix,Stamp> applied=new WeakHashMap<>();
    private final Map<Matrix,Long> retry=new WeakHashMap<>();
    private long serial;

    public ConsolePresets(String key){super(key);}
    static ConsolePresets get(WorldServer world){
        WorldServer root=DimensionManager.getWorld(0);
        if(world==null||root==null||!world.isCallingFromMinecraftThread())return null;
        var store=root.getMapStorage();
        var old=(ConsolePresets)store.getOrLoadData(ConsolePresets.class,KEY);
        if(old!=null)return old;
        var result=new ConsolePresets(KEY);
        store.setData(KEY,result);
        return result;
    }
    static NBTTagCompound normalize(NBTTagCompound tag){
        if(!Matrix.validConfig(tag))throw new IllegalArgumentException("Invalid lane");
        NBTTagCompound n=new NBTTagCompound();
        n.setString("Title",tag.getString("Title"));
        for(int i=0;i<Matrix.MEDIA;i++)n.setString("Amount"+i,Policy.parse(tag.getString("Amount"+i)).toString());
        for(String k:INTS)if(tag.hasKey(k,3))n.setInteger(k,tag.getInteger(k));
        for(String k:FLAGS)if(tag.hasKey(k,1))n.setBoolean(k,tag.getBoolean(k));
        n.setTag("Filter",RouteFilter.read(tag.getCompoundTag("Filter")).write());
        if(tag.hasKey("Recipe",10))n.setTag("Recipe",RecipeSpec.read(tag.getCompoundTag("Recipe")).write());
        if(!Matrix.validConfig(n))throw new IllegalArgumentException("Invalid lane");
        return n;
    }
    static String encode(NBTTagCompound[] lanes){
        StringJoiner join=new StringJoiner(".",PREFIX,"");
        for(var lane:lanes)join.add(Base64.getUrlEncoder().withoutPadding().encodeToString(GhostData.encode(lane)));
        String code=join.toString();
        if(code.length()>CODE_LIMIT)throw new IllegalArgumentException("Preset too large");
        return code;
    }
    static NBTTagCompound[] decode(String code){
        if(code==null||code.length()>CODE_LIMIT||!code.startsWith(PREFIX))throw new IllegalArgumentException("Preset format");
        String[] parts=code.substring(PREFIX.length()).split("\\.",-1);
        if(parts.length!=Matrix.LANES)throw new IllegalArgumentException("Preset lane count");
        var lanes=new NBTTagCompound[Matrix.LANES];
        for(int i=0;i<lanes.length;i++)lanes[i]=normalize(GhostData.decode(Base64.getUrlDecoder().decode(parts[i])));
        return lanes;
    }
    private boolean put(UUID user,String name,NBTTagCompound[] cfg){
        if(!NetworkBook.text(name,1,36)||ZERO.equals(user))return false;
        Key k=new Key(user,name);
        if(!presets.containsKey(k)&&(presets.size()>=2048||
                presets.keySet().stream().filter(p->p.owner.equals(user)).limit(MAX_PRESETS).count()>=MAX_PRESETS))return false;
        var code=encode(cfg);
        var verified=decode(code); // Disk and clipboard readers use this same bounded format.
        presets.put(k,new Preset(++serial,code,verified));markDirty();
        return true;
    }
    boolean capture(EntityPlayerMP p,Matrix node,String name){
        if(node==null||!node.permits(p,false))return false;
        var lanes=new NBTTagCompound[Matrix.LANES];
        for(int i=0;i<lanes.length;i++)lanes[i]=normalize(Matrix.config(node.lanes[i]));
        return put(p.getUniqueID(),name,lanes);
    }
    boolean ingest(UUID user,String name,String code){return put(user,name,decode(code));}
    boolean erase(UUID user,String name){
        Key k=new Key(user,name);
        if(presets.remove(k)==null)return false;
        groups.values().removeIf(k::equals);markDirty();return true;
    }
    String export(UUID user,String name){
        Preset p=presets.get(new Key(user,name));
        return p==null?"":p.code;
    }
    List<Option> list(UUID user, UUID network){
        return presets.keySet().stream().filter(k->k.owner.equals(user)).sorted(Comparator.comparing(Key::name))
            .map(k->new Option(k.name,groups.entrySet().stream().filter(e->e.getValue().equals(k)&&e.getKey().net.equals(network))
                .map(e->e.getKey().label).sorted().findFirst().orElse(""))).toList();
    }
    private static boolean permitted(NetworkBook book,UUID user,Matrix node,UUID net){
        return node!=null&&node.onServer()&&user.equals(node.owner())&&net.equals(node.network())&&book.canUse(net,user);
    }
    private static RouteFilter[] accepts(Matrix target,Preset p){
        if(target.hasUnsettled())return null;
        var filters=new RouteFilter[Matrix.LANES];
        for(int i=0;i<filters.length;i++){
            var n=p.lanes[i];
            filters[i]=RouteFilter.read(n.getCompoundTag("Filter"));
            if(!MatrixEdit.eligible(n))return null;
        }
        return filters;
    }
    private static void install(Matrix target,Preset p,RouteFilter[] filters){
        for(int i=0;i<filters.length;i++)Matrix.configure(target.lanes[i],p.lanes[i],filters[i]);
        target.apply();
    }
    boolean apply(EntityPlayerMP p,NetworkBook b,Matrix selected,UUID net,String name,boolean group){
        UUID user=p.getUniqueID(); Preset preset=presets.get(new Key(user,name));
        if(preset==null||!permitted(b,user,selected,net)||!selected.permits(p,false))return false;
        var targets=group&&!selected.label().isEmpty()?Matrix.loaded().stream().filter(
                n->permitted(b,user,n,net)&&n.label().equals(selected.label())&&n.permits(p,false)).limit(65).toList():List.of(selected);
        if(group&&selected.label().isEmpty()||targets.size()>64)return false;
        List<RouteFilter[]> filters=new ArrayList<>();
        for(var target:targets){
            RouteFilter[] bank=accepts(target,preset);
            if(bank==null)return false;
            filters.add(bank);
        }
        for(int i=0;i<targets.size();i++)install(targets.get(i),preset,filters.get(i));
        return true;
    }
    boolean bind(EntityPlayerMP p,NetworkBook b,Matrix selected,UUID net,String name,boolean unlink){
        UUID user=p.getUniqueID();
        if(!permitted(b,user,selected,net)||!selected.permits(p,false)||selected.label().isEmpty())return false;
        Group g=new Group(user,net,selected.label());
        if(unlink){if(groups.remove(g)==null)return false;}
        else {
            Key k=new Key(user,name);
            if(!presets.containsKey(k)||!groups.containsKey(g)&&(groups.size()>=4096||
                    groups.keySet().stream().filter(t->t.owner.equals(user)).limit(MAX_RULES).count()>=MAX_RULES))return false;
            groups.put(g,k);
        }
        markDirty();
        return true;
    }
    /** Apply once for each attachment/load, network/label change, or saved blueprint revision. */
    static void sync(Matrix m,WorldServer world){
        var b=NetworkBook.get(world); var p=get(world);
        if(b==null||p==null)return;
        p.syncOne(m,b,world.getTotalWorldTime());
    }
    private void syncOne(Matrix m,NetworkBook b,long now){
        UUID net=m.network(), owner=m.owner();
        if(net==null||owner==null||m.label().isEmpty()||!m.onServer()||!b.canUse(net,owner)){
            applied.remove(m);retry.remove(m);return;
        }
        Group g=new Group(owner,net,m.label()); Key k=groups.get(g);
        Preset p=presets.get(k);
        if(p==null){applied.remove(m);retry.remove(m);return;}
        Stamp stamp=new Stamp(g,k,p.revision);
        if(stamp.equals(applied.get(m))||retry.getOrDefault(m,Long.MIN_VALUE)>now)return;
        retry.put(m,now+20L);
        var filters=accepts(m,p);
        if(filters==null)return;
        applied.put(m,stamp);retry.remove(m);
        install(m,p,filters);
    }
    static void forget(Matrix m, WorldServer world){
        var p=get(world);if(p!=null){p.applied.remove(m);p.retry.remove(m);}
    }
    @Override public void readFromNBT(NBTTagCompound n){
        presets.clear();groups.clear();applied.clear();retry.clear();serial=0;
        var entries=n.getTagList("Presets",10);
        for(int i=0;i<Math.min(2048,entries.tagCount());i++){
            var e=entries.getCompoundTagAt(i);if(!e.hasUniqueId("Owner"))continue;
            try{ put(e.getUniqueId("Owner"),e.getString("Name"),decode(e.getString("Code"))); }
            catch(RuntimeException malformed){/* ignore only the damaged entry */}
        }
        var rules=n.getTagList("Groups",10);
        for(int i=0;i<Math.min(4096,rules.tagCount());i++){
            var e=rules.getCompoundTagAt(i);
            if(!e.hasUniqueId("Owner")||!e.hasUniqueId("Net")||!NetworkBook.text(e.getString("Label"),1,32))continue;
            var user=e.getUniqueId("Owner");var key=new Key(user,e.getString("Name"));
            if(presets.containsKey(key)&&groups.keySet().stream().filter(t->t.owner.equals(user)).limit(MAX_RULES).count()<MAX_RULES)
                groups.put(new Group(user,e.getUniqueId("Net"),e.getString("Label")),key);
        }
    }
    @Override public NBTTagCompound writeToNBT(NBTTagCompound n){
        var entries=new NBTTagList();var rules=new NBTTagList();
        presets.forEach((k,p)->{
            var e=new NBTTagCompound();e.setUniqueId("Owner",k.owner);e.setString("Name",k.name);e.setString("Code",p.code);entries.appendTag(e);
        });
        groups.forEach((g,k)->{
            var e=new NBTTagCompound();e.setUniqueId("Owner",g.owner);e.setUniqueId("Net",g.net);e.setString("Label",g.label);
            e.setString("Name",k.name);rules.appendTag(e);
        });
        n.setTag("Presets",entries);n.setTag("Groups",rules);return n;
    }
}
