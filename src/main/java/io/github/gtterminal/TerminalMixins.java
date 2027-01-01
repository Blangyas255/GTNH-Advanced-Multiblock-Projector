package io.github.gtterminal;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class TerminalMixins implements ILateMixinLoader {

    public String getMixinConfig() {
        return "mixins.gtterminal.json";
    }

    public List<String> getMixins(Set<String> mods) {
        List<String> enabled = new java.util.ArrayList<>(
            Arrays.asList("PieceWalkMixin", "PlayerSyncMixin", "ChannelMixin", "HatchMixin"));
        if (mods.contains("gregtech")) enabled.add("FootprintMixin");
        if (FMLLaunchHandler.side()
            .isClient()) {
            enabled.add("HintMixin");
            if (mods.contains("angelica") && !Boolean.getBoolean("gtterminal.nativeDisplay"))
                enabled.add("SectionSwapMixin");
        }
        if (mods.contains("sciencenotleisure")) {
            enabled.add("FixedShapeMixin");
            if (!Boolean.getBoolean("gtterminal.disableChipAirCheck")) enabled.add("ChipAirMixin");
            if (!Boolean.getBoolean("gtterminal.disableBatchUpdates")) enabled.add("SeedMixin");
            if (mods.contains("etfuturum") && !Boolean.getBoolean("gtterminal.disableBeaconAlias"))
                enabled.add("ChipBeaconMixin");
        }
        return enabled;
    }
}
