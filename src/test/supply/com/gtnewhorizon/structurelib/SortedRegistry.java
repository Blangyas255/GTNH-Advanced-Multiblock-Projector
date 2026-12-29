package com.gtnewhorizon.structurelib;
import net.minecraft.entity.player.EntityPlayerMP; import java.util.Map;
import java.util.TreeMap; public class SortedRegistry<T> { private Map<String,T> m=new TreeMap<>(); public SortedRegistry(String name){} public void register(String key,T value){m.put(key,value);} public Iterable<T> getPlayerOrdering(EntityPlayerMP player){return m.values();} }
