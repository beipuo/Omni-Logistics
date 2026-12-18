package dev.jiuqian.omni;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.*;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.UUID;

/** A non-moving attachment. Host tiles are remote inventories, not a second copy of node state. */
public final class Clip extends Entity {
    private static final DataParameter<Integer> SIDE = EntityDataManager.createKey(Clip.class, DataSerializers.VARINT);
    private static final DataParameter<BlockPos> HOST = EntityDataManager.createKey(Clip.class, DataSerializers.BLOCK_POS);
    private static final DataParameter<Integer> SIGNAL = EntityDataManager.createKey(Clip.class, DataSerializers.VARINT);
    static final int JOINED=1, SEND=2, RECEIVE=4, CARGO=8, FAULT=16, HIDDEN=32, ACTIVE_IN=64, ACTIVE_OUT=128, ACTIVE=ACTIVE_IN|ACTIVE_OUT, RESTRICTED=256;
    private int incomingUntil,outgoingUntil;
    private boolean cargoChanged;
    final Matrix matrix;
    ResourceLocation hostBlock;
    UUID hostSeal;
    private static final String SEAL = "OmniLogisticsHost";
    private int absent;

    public Clip(World world) {
        super(world);
        // Observers only need the synchronized pose and signal, never the 36 server ports.
        matrix=world!=null&&world.isRemote?null:new Matrix(this);
        setSize(.44f, .44f);
        setNoGravity(true);
        noClip = true;
    }

    @Override protected void entityInit() {
        dataManager.register(SIGNAL,0);
        dataManager.register(HOST, BlockPos.ORIGIN);
        dataManager.register(SIDE, EnumFacing.UP.getIndex());
    }

    int signal(){return dataManager.get(SIGNAL);}
    boolean hidden(){return (signal()&HIDDEN)!=0;}

    void cargoChanged(){cargoChanged=true;}

    void transferred(boolean outgoing){
        if(outgoing)outgoingUntil=ticksExisted+10;
        else incomingUntil=ticksExisted+10;
        int flag=outgoing?ACTIVE_OUT:ACTIVE_IN;
        if((signal()&flag)==0)refreshSignal();
    }

    /** Only public indicator bits travel to observers, never filters, IDs, or owner information. */
    void refreshSignal(){
        cargoChanged=false;
        int flags=(matrix.net==null?0:JOINED)|(matrix.hidden?HIDDEN:0);
        if(restricted())flags|=RESTRICTED;
        if(ticksExisted<incomingUntil)flags|=ACTIVE_IN;
        if(ticksExisted<outgoingUntil)flags|=ACTIVE_OUT;
        for(var lane:matrix.lanes){
            if(lane.enabled&&lane.mask!=0)flags|=lane.send?SEND:RECEIVE;
            if(lane.ledger.fault)flags|=FAULT;
            if(lane.ledger.active())flags|=CARGO;
            for(var peer:lane.peers){
                if(peer.fault)flags|=FAULT;
                if(peer.hasCargo())flags|=CARGO;
            }
        }
        if(flags!=signal())dataManager.set(SIGNAL,flags);
    }

    BlockPos host() { return dataManager.get(HOST); }
    EnumFacing outward() { return EnumFacing.byIndex(dataManager.get(SIDE)); }
    BlockPos anchor() { return host().offset(outward()); }

    boolean restricted(){return NetworkBlacklist.host(hostBlock);}

    static ResourceLocation hostType(World world,BlockPos pos){
        var block=world.getBlockState(pos).getBlock();
        // Vanilla swaps these block IDs while preserving the same furnace tile and its seal.
        return (block==Blocks.LIT_FURNACE?Blocks.FURNACE:block).getRegistryName();
    }

    void bind(BlockPos target, EnumFacing outward, UUID owner) {
        dataManager.set(HOST, target.toImmutable());
        dataManager.set(SIDE, outward.getIndex());
        hostBlock=hostType(world,target);
        TileEntity tile = world.getTileEntity(target);
        if (tile == null) throw new IllegalStateException("Attachment lost its host");
        NBTTagCompound identity = tile.getTileData();
        if (!identity.hasUniqueId(SEAL)) {
            identity.setUniqueId(SEAL,UUID.randomUUID());
            tile.markDirty();
        }
        hostSeal = identity.getUniqueId(SEAL);
        place();
        matrix.init(owner);
    }

    private void place() {
        BlockPos host = host();
        EnumFacing out = outward();
        setPosition(host.getX() + .5 + out.getXOffset() * .75,
                host.getY() + .5 + out.getYOffset() * .75 - height / 2,
                host.getZ() + .5 + out.getZOffset() * .75);
    }

    static boolean usable(World w, BlockPos p) {
        return p.getY() >= 0 && p.getY() <= 255 && w.isBlockLoaded(p, false);
    }

    boolean hasHost(){return hostTile()!=null;}

    /** Revalidate the installed tile on each commit, without a second world lookup or UUID allocation. */
    TileEntity hostTile(){
        BlockPos pos=host();
        if(hostSeal==null||hostBlock==null||!usable(world,pos))return null;
        TileEntity tile=world.getTileEntity(pos);
        if(tile==null||tile.isInvalid())return null;
        NBTTagCompound data=tile.getTileData();
        if(data.getLong(SEAL+"Most")!=hostSeal.getMostSignificantBits()
                ||data.getLong(SEAL+"Least")!=hostSeal.getLeastSignificantBits())return null;
        return hostBlock.equals(hostType(world,pos))?tile:null;
    }

    @Override public void onUpdate() {
        // Entity movement and portal travel are deliberately absent.
        super.onUpdate();
        if(world.isRemote)return;
        if(ticksExisted==incomingUntil||ticksExisted==outgoingUntil)refreshSignal();
        if((absent==0||absent>=20)&&ticksExisted!=1&&(ticksExisted+getEntityId())%10!=0)return;
        if(cargoChanged)refreshSignal();
        if(!usable(world,host()))return;
        if (!hasHost()) {
            if (++absent >= 20 && !matrix.hasUnsettled()) remove(null,true);
            return;
        }
        absent = 0;
        if(matrix.net!=null&&!matrix.label.isEmpty()&&world instanceof net.minecraft.world.WorldServer server)
            ConsolePresets.sync(matrix,server);
    }

    @Override public void onAddedToWorld() {
        super.onAddedToWorld();
        if(world.isRemote)ClipFrames.track(this);
        else {
            place();
            matrix.attach();
            refreshSignal();
        }
    }

    @Override public void onRemovedFromWorld() {
        if(world.isRemote)ClipFrames.untrack(this);
        else matrix.detach();
        super.onRemovedFromWorld();
    }

    @Override public void setDead() {
        if (!world.isRemote) matrix.detach();
        super.setDead();
    }

    @Override public net.minecraft.util.math.AxisAlignedBB getEntityBoundingBox(){
        if(world!=null&&world.isRemote&&dataManager!=null){
            var socket=ClipFrames.hitbox(this);
            if(socket!=null)return socket;
        }
        return super.getEntityBoundingBox();
    }

    @Override public boolean canBeCollidedWith() { return !isDead && (!world.isRemote || NodeClient.holdingWrench()); }
    @Override public float getCollisionBorderSize(){return 0;}
    @Override public boolean canBePushed() { return false; }
    @Override public boolean isImmuneToExplosions() { return true; }
    @Override public boolean attackEntityFrom(DamageSource source, float amount) { return false; }

    @Override public boolean processInitialInteract(EntityPlayer p, EnumHand hand) {
        if (hand != EnumHand.MAIN_HAND || p.getHeldItemMainhand().getItem() != Omni.wrench) return false;
        if(world.isRemote || !(p instanceof EntityPlayerMP player))return true;
        if(!matrix.permits(player,true)){
            WrenchItem.message(player,"omni.denied");return true;
        }
        ItemStack tool=p.getHeldItemMainhand();
        int mode=WrenchItem.mode(tool);
        if(mode==WrenchItem.COPY&&!p.isSneaking()){
            try{
                WrenchItem.message(player,NodeTemplate.copy(player,matrix)?"omni.wrench.copied":"omni.rejected");
            }catch(RuntimeException|LinkageError invalid){WrenchItem.message(player,"omni.matrix.too_large");}
        }else if(mode==WrenchItem.COPY || mode==WrenchItem.SINGLE&&!p.isSneaking()){
            MatrixEdit.show(player,matrix,0,() -> matrix.permits(player,true)
                    && player.getHeldItemMainhand()==tool && tool.getItem()==Omni.wrench);
        }else if(mode==WrenchItem.SINGLE){
            if(!matrix.hasUnsettled())remove(player,!p.capabilities.isCreativeMode);
            else WrenchItem.message(player,"omni.cargo_lock");
        }else WrenchItem.message(player,"omni.wrench.mode."+mode);
        return true;
    }

    private void remove(EntityPlayerMP recipient, boolean returnItem) {
        if (isDead) return;
        matrix.release(recipient);
        if (returnItem) {
            ItemStack recovered = new ItemStack(Omni.clip);
            if (recipient == null) InventoryHelper.spawnItemStack(world, posX, posY, posZ, recovered);
            else ClipItem.returnInventory(recipient,recovered);
        }
        setDead();
    }

    @Override protected void writeEntityToNBT(NBTTagCompound nbt) {
        nbt.setLong("Host", host().toLong());
        nbt.setByte("Side", (byte) outward().getIndex());
        if(hostBlock!=null)nbt.setString("Block",hostBlock.toString());
        if (hostSeal != null) nbt.setUniqueId("Seal",hostSeal);
        if(matrix!=null)nbt.setTag("Matrix", matrix.write());
    }

    @Override protected void readEntityFromNBT(NBTTagCompound nbt) {
        dataManager.set(HOST, BlockPos.fromLong(nbt.getLong("Host")));
        dataManager.set(SIDE, EnumFacing.byIndex(nbt.getByte("Side")).getIndex());
        hostBlock=nbt.hasKey("Block",8)?new ResourceLocation(nbt.getString("Block")):null;
        hostSeal = nbt.hasUniqueId("Seal") ? nbt.getUniqueId("Seal") : null;
        if(matrix!=null)matrix.read(nbt.getCompoundTag("Matrix"));
    }
}
