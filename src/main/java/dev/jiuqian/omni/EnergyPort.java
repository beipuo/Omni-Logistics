package dev.jiuqian.omni;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

/** FE has only one resource. Keep a primitive balance through simulation, commit and recovery. */
final class EnergyPort {
    private EnergyPort(){}

    private static IEnergyStorage open(Relay port,TileEntity tile){
        var capability=CapabilityEnergy.ENERGY;
        return tile==null||capability==null?null:tile.getCapability(capability,port.accessFace());
    }

    private static int checked(int actual,int ask){
        if(actual<0||actual>ask)throw new IllegalStateException("Invalid FE response: "+actual+" of "+ask);
        return actual;
    }

    static int route(Relay source,Relay sink,int budget){
        boolean fresh=source.energy==0;
        int ask=fresh?budget:Math.min(budget,source.energy);
        if(fresh&&ask<source.batch())return 0;
        TileEntity src=source.targetTile();
        if(src==null)return 0;
        IEnergyStorage from=open(source,src);
        if(fresh){
            if(from==null||!from.canExtract())return 0;
            ask=checked(from.extractEnergy(ask,true),ask);
            if(ask==0||ask<source.batch())return 0;
        }
        TileEntity dst=sink.targetTile();
        if(dst==null||src==dst)return 0;
        IEnergyStorage to=open(sink,dst);
        if(to==null||from==to||!to.canReceive())return 0;
        int room=checked(to.receiveEnergy(ask,true),ask);
        if(room==0||fresh&&room<source.batch())return 0;
        if(fresh){
            if(source.targetTile()!=src||sink.targetTile()!=dst)return 0;
            source.energy=checked(from.extractEnergy(room,false),room);
            if(source.energy==0)return 0;
            source.save();
            room=source.energy;
        }
        if(!source.live()||!sink.live()||sink.targetTile()!=dst)return 0;
        // Extraction may change the receiving multiblock's exposed capability.
        to=open(sink,dst);
        if(to==null||to==from||!to.canReceive())return 0;
        return deliver(source,to,room);
    }

    static boolean restore(Relay source,TileEntity host,int limit){
        IEnergyStorage original=open(source,host);
        return original!=null&&original.canReceive()&&deliver(source,original,Math.min(source.energy,limit))>0;
    }

    private static int deliver(Relay source,IEnergyStorage target,int amount){
        int moved=checked(target.receiveEnergy(amount,false),amount);
        if(moved>0){
            source.energy-=moved;
            source.save();
        }
        return moved;
    }
}
