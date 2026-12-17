package dev.jiuqian.omni;

import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;

/** Acknowledged ingress/egress. Armed operation means an uncertain external side effect on reload. */
final class RecipeLedger {
    UUID target;
    int lane,sets;
    int[] gathered=new int[0],shipped=new int[0];
    boolean sending,armed,fault,returning;
    NBTTagCompound opaque=new NBTTagCompound();

    boolean active(){return target!=null||fault||!opaque.isEmpty();}
    void begin(UUID target,int lane,int sets,int count){
        this.target=target;this.lane=lane;this.sets=sets;
        gathered=new int[count];shipped=new int[count];
        sending=armed=fault=returning=false;
    }
    void clear(){target=null;gathered=shipped=new int[0];sending=armed=fault=returning=false;opaque=new NBTTagCompound();}
    int held(int index){return Math.max(0,gathered[index]-shipped[index]);}
    NBTTagCompound write(){
        if(!opaque.isEmpty())return opaque.copy();
        NBTTagCompound n=new NBTTagCompound();
        if(target!=null)n.setUniqueId("Target",target);
        n.setInteger("Lane",lane);n.setInteger("Sets",sets);
        n.setIntArray("In",gathered);n.setIntArray("Out",shipped);
        n.setBoolean("Sending",sending);n.setBoolean("Armed",armed);n.setBoolean("Fault",fault);n.setBoolean("Returning",returning);
        return n;
    }
    void read(NBTTagCompound n,RecipeSpec spec){
        clear();
        if(n.isEmpty())return;
        if(!n.hasUniqueId("Target")||spec.empty()){
            fault=true;opaque=n.copy();return;
        }
        target=n.getUniqueId("Target");lane=n.getInteger("Lane");sets=n.getInteger("Sets");
        gathered=n.getIntArray("In");shipped=n.getIntArray("Out");
        sending=n.getBoolean("Sending");armed=n.getBoolean("Armed");fault=n.getBoolean("Fault")||armed;returning=n.getBoolean("Returning");
        if(lane<0||lane>=9||sets<1||sets>64||gathered.length!=spec.needs.size()||shipped.length!=spec.needs.size()){
            fault=true;opaque=n.copy();return;
        }
        for(int i=0;i<gathered.length;i++){
            RecipeSpec.Need specNeed=spec.needs.get(i);
            long planned=(long)sets*specNeed.count();
            if(planned>(specNeed.kind()==0?4096:64000)||gathered[i]<0||gathered[i]>planned||shipped[i]<0
                    ||shipped[i]>gathered[i]||!sending&&!returning&&shipped[i]!=0||sending&&gathered[i]!=planned){
                fault=true;opaque=n.copy();return;
            }
        }
    }
    int outstanding(int kind,RecipeSpec spec){
        if(gathered.length!=spec.needs.size()||shipped.length!=gathered.length)return 0;
        int result=0;
        for(int i=0;i<gathered.length;i++)if(spec.needs.get(i).kind()==kind)result+=held(i);
        return result;
    }
}
