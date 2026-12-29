package net.minecraft.entity.player;
import net.minecraft.inventory.*;
public class EntityPlayer { public InventoryPlayer inventory = new InventoryPlayer(this); public Container inventoryContainer = new Container(); public InventoryEnderChest getInventoryEnderChest(){return null;} }
