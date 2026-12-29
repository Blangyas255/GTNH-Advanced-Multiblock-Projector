package net.minecraft.item;
import net.minecraft.nbt.NBTTagCompound;
public class ItemStack {
    public final Item item;
    public int stackSize;
    public int meta;
    public NBTTagCompound stackTagCompound;
    public ItemStack(Item i, int qty, int dmg) { item=i; stackSize=qty; meta=dmg; }
    public Item getItem() { return item; }
    public boolean hasTagCompound() { return stackTagCompound!=null; }
    public int getItemDamage() { return meta; }
    public void setTagCompound(NBTTagCompound tag) { stackTagCompound=tag; }
    public ItemStack copy() {
        ItemStack clone = new ItemStack(item,stackSize,meta);
        clone.stackTagCompound = stackTagCompound;
        return clone;
    }
}
