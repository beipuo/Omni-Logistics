package dev.jiuqian.omni;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.DimensionManager;

public final class NetworkBook extends WorldSavedData {
    private static final String KEY = "omnilogistics_networks_v3";
    private static final UUID ZERO = new UUID(0,0);
    private final Map<UUID,Entry> entries = new HashMap<>();
    record Point(UUID network,int lane) {}
    public record RackView(UUID id,UUID first,UUID second,int[] lanesA,int[] lanesB) {}
    private record BridgeKey(UUID node,int lane) {}
    private record Bridge(UUID owner,Point from,Point to) {}
    private final Map<BridgeKey,Bridge> bridges = new HashMap<>();

    public record Entry(UUID id, UUID owner, String name, Set<UUID> members, List<String> labels) {
        public Entry {
            members = Set.copyOf(members);
            labels = List.copyOf(labels);
        }
    }

    public NetworkBook(String key) { super(key); }
    public static NetworkBook get(WorldServer session) {
        WorldServer root = DimensionManager.getWorld(0);
        if (session == null || root == null || !session.isCallingFromMinecraftThread()) return null;
        NetworkBook b = (NetworkBook) root.getMapStorage().getOrLoadData(NetworkBook.class,KEY);
        if (b == null) {
            b = new NetworkBook(KEY);
            root.getMapStorage().setData(KEY,b);
        }
        return b;
    }

    static boolean text(String name,int min,int max) {
        return name != null && name.length() >= min && name.length() <= max
                && name.chars().noneMatch(c -> Character.isISOControl(c) || c == '§')
                && (name.isEmpty() || !name.isBlank());
    }

    static UUID oldId(UUID owner,String line) {
        if (owner == null || !Policy.valid(line)) return null;
        return UUID.nameUUIDFromBytes(("omnilogistics:v2:" + owner + "/" + line).getBytes(StandardCharsets.UTF_8));
    }

    UUID migrate(UUID owner,String line) {
        UUID id = oldId(owner,line);
        if (id != null && !entries.containsKey(id)) {
            entries.put(id,initial(id,owner,line));
            markDirty();
        }
        return id;
    }

    private Entry initial(UUID id,UUID owner,String name) {
        return new Entry(id,owner,name,Set.of(),Collections.nCopies(9,""));
    }

    public UUID create(UUID owner,String name) {
        if (owner == null || ZERO.equals(owner) || !text(name,1,40)
                || entries.size() >= 65536 || entries.values().stream().filter(e -> e.owner.equals(owner)).limit(128).count() >= 128) return null;
        UUID id;
        do { id = UUID.randomUUID(); } while (entries.containsKey(id));
        entries.put(id,initial(id,owner,name));
        markDirty();
        return id;
    }

    public Entry entry(UUID id) { return entries.get(id); }
    public boolean canUse(UUID id,UUID player) {
        Entry e = entry(id);
        return e != null && player != null && (e.owner.equals(player) || e.members.contains(player));
    }

    public List<Entry> visible(UUID player) {
        return entries.values().stream()
                .filter(e -> canUse(e.id,player))
                .sorted(Comparator.comparing(Entry::name).thenComparing(Entry::id))
                .toList();
    }

    public boolean rename(UUID id,UUID owner,String name) {
        Entry e = entry(id);
        if (e == null || !e.owner.equals(owner) || !text(name,1,40)) return false;
        entries.put(id,new Entry(id,owner,name,e.members,e.labels));
        markDirty();
        return true;
    }

    public boolean member(UUID id,UUID owner,UUID person,boolean allow) {
        Entry e = entry(id);
        if (e == null || !e.owner.equals(owner) || person == null || ZERO.equals(person) || owner.equals(person)) return false;
        Set<UUID> members = new HashSet<>(e.members);
        if (allow) {
            if (members.size() >= 32 && !members.contains(person)) return false;
            members.add(person);
        } else members.remove(person);
        entries.put(id,new Entry(id,owner,e.name,members,e.labels));
        for (Matrix node:Matrix.loaded()) if (id.equals(node.network())) node.apply();
        markDirty();
        return true;
    }

    public boolean label(UUID id,UUID owner,int lane,String name) {
        Entry e = entry(id);
        if (e == null || !e.owner.equals(owner) || lane < 0 || lane >= 9 || !text(name,0,24)) return false;
        List<String> labels = new ArrayList<>(e.labels);
        labels.set(lane,name);
        entries.put(id,new Entry(id,owner,e.name,e.members,labels));
        markDirty();
        return true;
    }

    Point bridge(UUID node,int lane,UUID origin,UUID owner) {
        Bridge b=bridges.get(new BridgeKey(node,lane));
        return b!=null && b.owner.equals(owner) && b.from.network.equals(origin)
                && owns(b.from.network,owner) && owns(b.to.network,owner) ? b.to : null;
    }

    boolean owns(UUID net,UUID user) {
        Entry e=entry(net);
        return e!=null && e.owner.equals(user);
    }

    /** Compute only direct physically loaded edges. Never call this again on the result. */
    Set<Point> rackLinks(Point source) {
        Set<Point> next=new LinkedHashSet<>();
        for(BridgeRack.Tile rack:BridgeRack.loaded()){
            if(!rack.active())continue;
            RackView info=rack.view();
            UUID a=info.first(),b=info.second();
            if(a.equals(b)||!owns(a,rack.owner())||!owns(b,rack.owner()))continue;
            boolean forward=source.network.equals(a),back=source.network.equals(b);
            if(!forward&&!back)continue;
            for(int n=0;n<3;n++){
                int x=info.lanesA()[n],y=info.lanesB()[n];
                if(x<0||x>=9||y<0||y>=9)continue;
                if(forward&&source.lane==x)next.add(new Point(b,y));
                if(back&&source.lane==y)next.add(new Point(a,x));
                if(next.size()>=64)return next;
            }
        }
        return next;
    }

    boolean setBridge(UUID node,int index,UUID owner,UUID primary,UUID secondary,int target) {
        if (node==null || index<0 || index>=9) return false;
        BridgeKey key=new BridgeKey(node,index);
        if (secondary==null) {
            Bridge current=bridges.get(key);
            if (current==null) return true;
            if (!current.owner.equals(owner)) return false;
            bridges.remove(key); markDirty(); return true;
        }
        if (target<0 || target>=9 || !owns(primary,owner) || !owns(secondary,owner)
                || bridges.size()>=8192 && !bridges.containsKey(key)) return false;
        Point from=new Point(primary,index), to=new Point(secondary,target);
        if (from.equals(to)) return false;
        if (createsCycle(key,from,to)) return false;
        bridges.put(key,new Bridge(owner,from,to));
        markDirty();
        return true;
    }

    void clearBridges(UUID node,UUID owner) {
        if (bridges.entrySet().removeIf(e -> e.getKey().node.equals(node) && e.getValue().owner.equals(owner))) markDirty();
    }

    private boolean createsCycle(BridgeKey replacing,Point from,Point to) {
        Map<Point,List<Point>> graph=new HashMap<>();
        for (var e:bridges.entrySet()) if (!e.getKey().equals(replacing)) {
            Bridge b=e.getValue();
            graph.computeIfAbsent(b.from,k->new ArrayList<>()).add(b.to);
        }
        Set<Point> seen=new HashSet<>();
        ArrayDeque<Point> pending=new ArrayDeque<>();
        pending.add(to);
        while (!pending.isEmpty()) {
            Point next=pending.removeFirst();
            if (from.equals(next)) return true;
            if (seen.add(next)) pending.addAll(graph.getOrDefault(next,List.of()));
        }
        return false;
    }

    @Override public void readFromNBT(NBTTagCompound nbt) {
        entries.clear();
        bridges.clear();
        NBTTagList list = nbt.getTagList("Nets",10);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound data = list.getCompoundTagAt(i);
            if (!data.hasUniqueId("Key") || !data.hasUniqueId("Owner") || !text(data.getString("Name"),1,40)) continue;
            UUID id = data.getUniqueId("Key"), owner = data.getUniqueId("Owner");
            Set<UUID> members = new HashSet<>();
            List<String> labels = new ArrayList<>(Collections.nCopies(9,""));
            NBTTagList group = data.getTagList("Users",10);
            for (int j = 0; j < Math.min(group.tagCount(),32); j++) {
                NBTTagCompound user = group.getCompoundTagAt(j);
                if (user.hasUniqueId("User")) members.add(user.getUniqueId("User"));
            }
            for (int j = 0; j < 9; j++) {
                String label = data.getString("L" + j);
                if (text(label,0,24)) labels.set(j,label);
            }
            entries.put(id,new Entry(id,owner,data.getString("Name"),members,labels));
        }
        NBTTagList links=nbt.getTagList("Bridges",10);
        for(int i=0;i<Math.min(links.tagCount(),8192);i++) {
            NBTTagCompound b=links.getCompoundTagAt(i);
            if(b.hasUniqueId("Node")&&b.hasUniqueId("Owner")&&b.hasUniqueId("From")&&b.hasUniqueId("To"))
                setBridge(b.getUniqueId("Node"),b.getInteger("Index"),b.getUniqueId("Owner"),
                        b.getUniqueId("From"),b.getUniqueId("To"),b.getInteger("Target"));
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        NBTTagList list = new NBTTagList();
        for (Entry e : entries.values()) {
            NBTTagCompound data = new NBTTagCompound();
            data.setUniqueId("Key",e.id);
            data.setUniqueId("Owner",e.owner);
            data.setString("Name",e.name);
            NBTTagList users = new NBTTagList();
            for (UUID uuid : e.members) {
                NBTTagCompound user = new NBTTagCompound();
                user.setUniqueId("User",uuid);
                users.appendTag(user);
            }
            data.setTag("Users",users);
            for (int j = 0; j < 9; j++) data.setString("L" + j,e.labels.get(j));
            list.appendTag(data);
        }
        tag.setTag("Nets",list);
        NBTTagList links=new NBTTagList();
        for (var e:bridges.entrySet()) {
            BridgeKey key=e.getKey(); Bridge b=e.getValue();
            NBTTagCompound n=new NBTTagCompound();
            n.setUniqueId("Node",key.node);
            n.setUniqueId("Owner",b.owner);
            n.setUniqueId("From",b.from.network);
            n.setUniqueId("To",b.to.network);
            n.setInteger("Index",key.lane);
            n.setInteger("Target",b.to.lane);
            links.appendTag(n);
        }
        tag.setTag("Bridges",links);
        return tag;
    }
}
