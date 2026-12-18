package dev.jiuqian.omni;

import java.util.List;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

enum Upgrade {
    BASE("",1,20),
    COPPER("copper",5,10),
    IRON("iron",10,5),
    GOLD("gold",25,1),
    DIAMOND("diamond",50,1),
    NETHERITE("netherite",100,1),
    CREATIVE("creative",0,1);

    static final Upgrade[] TIERS=values();
    final String id;
    final int multiplier,minDelay;
    private Item card;

    Upgrade(String metal,int multiplier,int minDelay){
        this.id=metal.isEmpty()?"base":metal+"_upgrade";
        this.multiplier=multiplier;
        this.minDelay=minDelay;
    }
    Item register(){
        if(this==BASE||card!=null)throw new IllegalStateException("Invalid card registration");
        card=new Card(this).setRegistryName(Omni.id(id)).setTranslationKey(Omni.ID+"."+id)
                .setCreativeTab(CreativeTabs.REDSTONE);
        return card;
    }
    static Upgrade of(ItemStack stack){
        return !stack.isEmpty() && stack.getItem() instanceof Card c && !stack.hasTagCompound()
                && stack.getItemDamage()==0?c.tier:BASE;
    }
    static Upgrade byId(int id){
        if(id<0||id>=TIERS.length)throw new IllegalArgumentException("Unknown upgrade");
        return TIERS[id];
    }
    Item item(){return card;}
    ItemStack stack(){return this==BASE?ItemStack.EMPTY:new ItemStack(card);}
    String capacity(int kind){return this==CREATIVE?"∞":Policy.capacity(kind,this).toString();}
    String formula(int kind){
        return this==CREATIVE?Policy.base(kind)+"*BigInteger=BigInteger":
                Policy.base(kind)+"*"+multiplier+"="+Policy.capacity(kind,this);
    }

    private static final class Card extends Item {
        final Upgrade tier;
        Card(Upgrade tier){this.tier=tier;}
        @Override @SideOnly(Side.CLIENT)
        public void addInformation(ItemStack stack,World world,List<String> tooltip,ITooltipFlag flag){
            tooltip.add(new TextComponentTranslation("omni.matrix.capacity",tier.formula(0),tier.formula(1)+" mB",tier.formula(2)+" RF").getFormattedText());
            tooltip.add(new TextComponentTranslation("omni.matrix.delay_range",tier.minDelay).getFormattedText());
        }
    }
}
