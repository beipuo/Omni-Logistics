package dev.jiuqian.omni;

import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.*;
import net.minecraft.item.*;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.*;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.*;

/** A physical, loaded-only paired link. Each resource dispatch may take one rack edge. */
@Mod.EventBusSubscriber(modid=Omni.ID)
public final class BridgeRack {
    private static final UUID NONE=new UUID(0,0);
    private static final Map<UUID,Tile> LOADED=new LinkedHashMap<>();
    static final String KEY="bridge_rack";
    private static Block rack;
    private static Item shell;
    static void init(){GameRegistry.registerTileEntity(Tile.class,Omni.id(KEY));}
    static void stop(){LOADED.clear();}
    static Collection<Tile> loaded(){return LOADED.values();}

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event){
        rack=new RackBlock().setRegistryName(Omni.id(KEY)).setTranslationKey(Omni.ID+"."+KEY).setCreativeTab(CreativeTabs.REDSTONE);
        event.getRegistry().register(rack);
    }
    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event){
        shell=new ItemBlock(rack).setRegistryName(Omni.id(KEY));event.getRegistry().register(shell);
    }

    private static final class RackBlock extends Block {
        RackBlock(){super(Material.IRON);setHardness(3);setResistance(8);}
        @Override public boolean hasTileEntity(IBlockState s){return true;}
        @Override public TileEntity createTileEntity(World w,IBlockState s){return new Tile();}
        @Override public void onBlockPlacedBy(World w,BlockPos pos,IBlockState state,EntityLivingBase by,ItemStack item){
            if(!w.isRemote&&w.getTileEntity(pos) instanceof Tile t){
                t.forget();
                t.id=UUID.randomUUID();
                t.user=by instanceof EntityPlayerMP&&!(by instanceof FakePlayer)?by.getUniqueID():null;
                t.first=t.second=NONE;t.lanesA=blank();t.lanesB=blank();
                t.remember();t.markDirty();
            }
        }
        @Override public boolean onBlockActivated(World w,BlockPos pos,IBlockState state,EntityPlayer player,EnumHand hand,EnumFacing side,float x,float y,float z){
            if(hand!=EnumHand.MAIN_HAND)return false;
            if(!w.isRemote&&player instanceof EntityPlayerMP p&&w.getTileEntity(pos) instanceof Tile t&&t.allows(p))
                ConsoleControl.openRack(p,t);
            return true;
        }
    }
    static int[] blank(){return new int[]{-1,-1,-1};}
    public static final class Tile extends TileEntity {
        private UUID id=UUID.randomUUID(),user,first=NONE,second=NONE;
        private int[] lanesA=blank(),lanesB=blank();
        public UUID id(){return id;}
        public UUID owner(){return user;}
        public boolean active(){
            return world instanceof WorldServer w&&!isInvalid()
                    &&DimensionManager.getWorld(w.provider.getDimension())==w&&Clip.usable(w,pos)&&w.getTileEntity(pos)==this;
        }
        public boolean allows(EntityPlayerMP p){
            return active()&&p.world==world&&!p.isSpectator()&&p.isEntityAlive()&&!(p instanceof FakePlayer)&&p.getUniqueID().equals(user)
                    && p.getDistanceSqToCenter(pos)<=36&&world.isBlockModifiable(p,pos);
        }
        public NetworkBook.RackView view(){return new NetworkBook.RackView(id,first,second,lanesA.clone(),lanesB.clone());}
        public boolean edit(EntityPlayerMP p,UUID a,UUID b,int[] left,int[] right) {
            if(!allows(p)||a==null||b==null||left==null||right==null||left.length!=3||right.length!=3)return false;
            boolean clear=NONE.equals(a)&&NONE.equals(b);
            NetworkBook book=NetworkBook.get(p.getServerWorld());
            if(!clear&&(book==null||a.equals(b)||!book.owns(a,user)||!book.owns(b,user)))return false;
            boolean[] usedA=new boolean[9],usedB=new boolean[9];
            for(int k=0;k<3;k++){
                int l=left[k],r=right[k];
                if(l<0&&r<0&&l==-1&&r==-1)continue;
                if(clear||l<0||l>=9||r<0||r>=9||usedA[l]||usedB[r])return false;
                usedA[l]=usedB[r]=true;
            }
            first=a;second=b;lanesA=left.clone();lanesB=right.clone();markDirty();return true;
        }
        private void remember(){if(world instanceof WorldServer)LOADED.put(id,this);}
        private void forget(){LOADED.remove(id,this);}
        @Override public boolean onlyOpsCanSetNbt(){return true;}
        @Override public void onLoad(){super.onLoad();remember();}
        @Override public void invalidate(){forget();super.invalidate();}
        @Override public void onChunkUnload(){forget();super.onChunkUnload();}
        @Override public NBTTagCompound writeToNBT(NBTTagCompound n){
            super.writeToNBT(n);n.setUniqueId("Rack",id);
            if(user!=null)n.setUniqueId("Owner",user);
            n.setUniqueId("First",first);n.setUniqueId("Second",second);
            n.setIntArray("A",lanesA);n.setIntArray("B",lanesB);return n;
        }
        @Override public void readFromNBT(NBTTagCompound n){
            super.readFromNBT(n);forget();
            id=n.hasUniqueId("Rack")?n.getUniqueId("Rack"):UUID.randomUUID();
            user=n.hasUniqueId("Owner")?n.getUniqueId("Owner"):null;
            first=n.hasUniqueId("First")?n.getUniqueId("First"):NONE;
            second=n.hasUniqueId("Second")?n.getUniqueId("Second"):NONE;
            int[] a=n.getIntArray("A"),b=n.getIntArray("B");lanesA=a.length==3?a:blank();lanesB=b.length==3?b:blank();
        }
    }

    @Mod.EventBusSubscriber(modid=Omni.ID,value=Side.CLIENT)
    @SideOnly(Side.CLIENT)
    public static final class Models {
        @SubscribeEvent public static void models(net.minecraftforge.client.event.ModelRegistryEvent event){
            net.minecraftforge.client.model.ModelLoader.setCustomModelResourceLocation(shell,0,
                new net.minecraft.client.renderer.block.model.ModelResourceLocation(Omni.id(KEY),"inventory"));
        }
    }
}
