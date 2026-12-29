package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public interface IInventory { void setInventorySlotContents(int id, ItemStack stack); int getSizeInventory(); ItemStack getStackInSlot(int id); void markDirty(); }
