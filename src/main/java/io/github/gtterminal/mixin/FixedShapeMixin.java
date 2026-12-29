package io.github.gtterminal.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;

import io.github.gtterminal.TerminalWalk;

/**
 * Some GTNL controllers rebuild the same static shape on every invocation.
 * Reuse is scoped to an active terminal job or the same controller's GTNL
 * checkMachine right after it. No cached visitor, formed flag or live world state.
 * Optional so a changed GT helper cannot break startup.
 */
@Pseudo
@Mixin(targets = "gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase", remap = false)
public abstract class FixedShapeMixin {

    @ModifyVariable(
        method = "survivalBuildPiece(Ljava/lang/String;Lnet/minecraft/item/ItemStack;IIIILcom/gtnewhorizon/structurelib/structure/ISurvivalBuildEnvironment;ZZ)I",
        at = @At("HEAD"),
        argsOnly = true,
        ordinal = 1,
        require = 0,
        remap = false)
    private boolean gtterminal$deferPostCheck(boolean checkIfPlaced) {
        return checkIfPlaced && !TerminalWalk.deferCheck(this);
    }

    @Inject(method = "getCastedStructureDefinition", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void gtterminal$reuse(CallbackInfoReturnable<IStructureDefinition<?>> result) {
        IStructureDefinition<?> cached = TerminalWalk.lookup(this);
        if (cached != null) result.setReturnValue(cached);
    }

    @Inject(method = "getCastedStructureDefinition", at = @At("RETURN"), require = 0, remap = false)
    private void gtterminal$remember(CallbackInfoReturnable<IStructureDefinition<?>> result) {
        TerminalWalk.remember(this, result.getReturnValue());
    }
}
