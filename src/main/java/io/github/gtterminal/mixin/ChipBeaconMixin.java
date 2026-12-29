package io.github.gtterminal.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import io.github.gtterminal.BeaconAlias;

@Pseudo
@Mixin(targets = "com.science.gtnl.common.machine.multiblock.LapotronChip", remap = false)
public abstract class ChipBeaconMixin {

    @ModifyArgs(
        method = "getStructureDefinition",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizon/structurelib/structure/StructureDefinition$Builder;addElement(CLcom/gtnewhorizon/structurelib/structure/IStructureElement;)Lcom/gtnewhorizon/structurelib/structure/StructureDefinition$Builder;"),
        require = 0,
        remap = false)
    private void gtterminal$acceptConvertedBeacon(Args args) {
        if (Character.valueOf('K')
            .equals(args.get(0))) args.set(1, BeaconAlias.adapt(args.get(1)));
    }
}
