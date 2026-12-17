package dev.jiuqian.omni;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.*;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;

import java.util.UUID;

/** A non-moving attachment. Host tiles are remote inventories, not a second copy of node state. */
public final class Clip extends Entity {
    private static final DataParameter<Integer> SIDE = EntityDataManager.createKey(Clip.class, DataSerializers.VARINT);
    private static final DataParameter<BlockPos> HOST = EntityDataManager.createKey(Clip.class, DataSerializers.BLOCK_POS);
    final Matrix matrix = new Matrix(this);
    String hostBlock = "";
    UUID hostSeal;
    private static final String SEAL = "OmniLogisticsHost";
    private int absent;

    public Clip(World world) {
        super(world);
        setSize(.44f, .44f);
        setNoGravity(true);
        noClip = true;
    }

    @Override protected void entityInit() {
        dataManager.register(HOST, BlockPos.ORIGIN);
        dataManager.register(SIDE, EnumFacing.UP.getIndex());
    }

    BlockPos host() { return dataManager.get(HOST); }
    EnumFacing outward() { return EnumFacing.byIndex(dataManager.get(SIDE)); }
    BlockPos anchor() { return host().offset(outward()); }

    void bind(BlockPos target, EnumFacing outward, UUID owner) {
        dataManager.set(HOST, target.toImmutable());
        dataManager.set(SIDE, outward.getIndex());
        hostBlock = world.getBlockState(target).getBlock().getRegistryName().toString();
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

    boolean hasHost() {
        if (!usable(world, host())) return false;
        TileEntity t = world.getTileEntity(host());
        return t != null && !(t instanceof Relay) && !t.isInvalid() && hostSeal != null
                && t.getTileData().hasUniqueId(SEAL) && hostSeal.equals(t.getTileData().getUniqueId(SEAL))
                && hostBlock.equals(String.valueOf(world.getBlockState(host()).getBlock().getRegistryName()));
    }

    @Override public void onUpdate() {
        // Entity movement and portal travel are deliberately absent.
        super.onUpdate();
        if (world.isRemote || !usable(world, host())) return;
        if (!hasHost()) {
            matrix.tick(false);
            if (++absent >= 20 && !matrix.hasUnsettled()) remove(null,true);
            return;
        }
        absent = 0;
        matrix.tick(true);
    }

    @Override public void onAddedToWorld() {
        super.onAddedToWorld();
        if (!world.isRemote) {
            place();
            matrix.attach();
        }
    }

    @Override public void onRemovedFromWorld() {
        if (!world.isRemote) matrix.detach();
        super.onRemovedFromWorld();
    }

    @Override public void setDead() {
        if (!world.isRemote) matrix.detach();
        super.setDead();
    }

    @Override public boolean canBeCollidedWith() { return !isDead; }
    @Override public boolean canBePushed() { return false; }
    @Override public boolean isImmuneToExplosions() { return true; }
    @Override public boolean attackEntityFrom(DamageSource source, float amount) { return false; }

    @Override public boolean processInitialInteract(EntityPlayer p, EnumHand hand) {
        if (hand != EnumHand.MAIN_HAND || p.getHeldItemMainhand().getItem() != Omni.wrench) return false;
        if (!world.isRemote && p instanceof EntityPlayerMP player && matrix.permits(player,true)) {
            if (p.isSneaking()) {
                if (!matrix.hasUnsettled()) remove(player,!p.capabilities.isCreativeMode);
                else player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation("omni.cargo_lock"),true);
            } else MatrixEdit.show(player,matrix,0,() -> matrix.permits(player,true)
                    && player.getHeldItemMainhand().getItem() == Omni.wrench);
        }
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
        nbt.setString("Block", hostBlock);
        if (hostSeal != null) nbt.setUniqueId("Seal",hostSeal);
        nbt.setTag("Matrix", matrix.write());
    }

    @Override protected void readEntityFromNBT(NBTTagCompound nbt) {
        dataManager.set(HOST, BlockPos.fromLong(nbt.getLong("Host")));
        dataManager.set(SIDE, EnumFacing.byIndex(nbt.getByte("Side")).getIndex());
        hostBlock = nbt.getString("Block");
        hostSeal = nbt.hasUniqueId("Seal") ? nbt.getUniqueId("Seal") : null;
        if (nbt.hasKey("Matrix",10)) matrix.read(nbt.getCompoundTag("Matrix"));
        else matrix.migrate(nbt.getCompoundTag("Node"));
    }
}
