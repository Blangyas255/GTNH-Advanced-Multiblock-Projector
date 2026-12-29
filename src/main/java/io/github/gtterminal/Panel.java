package io.github.gtterminal;

import net.minecraft.util.StatCollector;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class Panel {

    static final int GOLD = 0x835508, BLUE = 0x105268;

    static String tr(String key, Object... args) {
        return StatCollector.translateToLocalFormatted("gtterminal." + key, args);
    }
}
