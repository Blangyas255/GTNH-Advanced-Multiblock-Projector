package io.github.gtterminal.mixin;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import io.github.gtterminal.ChipCheck;

@Pseudo
@Mixin(targets = "com.science.gtnl.common.machine.multiblock.LapotronChip", remap = false)
public abstract class ChipAirMixin {

    // -1 is the uninitialized channel, not the tier of empty space.
    // StructureLib requires null for a non-match. Leave all other results alone.
    @Inject(
        method = { "getTierGlass1(Lnet/minecraft/block/Block;I)Ljava/lang/Integer;",
            "getTierGlass2(Lnet/minecraft/block/Block;I)Ljava/lang/Integer;",
            "getLapisCaelestisTier(Lnet/minecraft/block/Block;I)Ljava/lang/Integer;" },
        at = @At("RETURN"),
        cancellable = true,
        require = 0,
        remap = false)
    private static void gtterminal$emptySpace(Block block, int meta, CallbackInfoReturnable<Integer> result) {
        if (block == Blocks.air && Integer.valueOf(-1)
            .equals(result.getReturnValue()) && ChipCheck.checkingChip()) result.setReturnValue(null);
    }
}
