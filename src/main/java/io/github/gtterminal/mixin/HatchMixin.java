package io.github.gtterminal.mixin;

import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement.PlaceResult;

import io.github.gtterminal.TerminalItem;

/**
 * Ordinary hatch elements have already offered their casing alternative at this point.
 * If GT's exclusive hatch still asks for a source, leave that dedicated slot empty.
 * Keep the original check and skip logic for existing hatches, other tools and add-ons.
 */
@Pseudo
@Mixin(targets = "gregtech.api.util.HatchElementBuilder$2", remap = false)
public abstract class HatchMixin {

    @Inject(
        method = "survivalPlaceBlock(Ljava/lang/Object;Lnet/minecraft/world/World;IIILnet/minecraft/item/ItemStack;Lcom/gtnewhorizon/structurelib/structure/AutoPlaceEnvironment;)Lcom/gtnewhorizon/structurelib/structure/IStructureElement$PlaceResult;",
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizon/structurelib/structure/AutoPlaceEnvironment;getSource()Lcom/gtnewhorizon/structurelib/structure/IItemSource;",
            ordinal = 0),
        require = 0,
        remap = false,
        cancellable = true)
    private void gtterminal$skipExclusive(Object owner, World world, int x, int y, int z, ItemStack trigger,
        AutoPlaceEnvironment env, CallbackInfoReturnable<PlaceResult> result) {
        if (TerminalItem.skipPorts(trigger)) result.setReturnValue(PlaceResult.SKIP);
    }
}
