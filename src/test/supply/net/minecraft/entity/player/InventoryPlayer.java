package net.minecraft.entity.player;
import net.minecraft.item.ItemStack;
public class InventoryPlayer implements net.minecraft.inventory.IInventory {
 public ItemStack[] mainInventory=new ItemStack[36]; public ItemStack[] armorInventory = new ItemStack[4]; public int dirty; public EntityPlayer player;
 public InventoryPlayer(EntityPlayer p){player=p;} public void setInventorySlotContents(int id,ItemStack s){mainInventory[id]=s;}
 public ItemStack getStackInSlot(int id){return id<36 ? mainInventory[id] : armorInventory[id-36];}
 public int getSizeInventory(){return 40;} public void markDirty(){dirty++;}
}
