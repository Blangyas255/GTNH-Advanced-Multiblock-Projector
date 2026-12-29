package net.minecraft.entity.player;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryEnderChest;
public class EntityPlayer { public InventoryPlayer inventory = new InventoryPlayer(this); public Container inventoryContainer = new Container(); public InventoryEnderChest getInventoryEnderChest(){return null;} }
