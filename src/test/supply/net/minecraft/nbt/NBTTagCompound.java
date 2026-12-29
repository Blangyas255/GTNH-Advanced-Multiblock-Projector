package net.minecraft.nbt;
public class NBTTagCompound {private boolean wildcard; public void setBoolean(String s, boolean b){wildcard=b;} public boolean getBoolean(String name){return wildcard;} public boolean hasNoTags(){return !wildcard;} }
