package io.github.gtterminal.mixin;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import io.github.gtterminal.TerminalWalk;

@Mixin(value = StructureUtility.class, remap = false)
public abstract class PieceWalkMixin {

    @Inject(method = "iterateV2", at = @At("HEAD"), cancellable = true, remap = false)
    private static <T> void gtterminal$piece(IStructureElement<T>[] elements, World w, ExtendedFacing facing, int x,
        int y, int z, int a, int b, int c, IStructureWalker<T> visitor, String kind,
        CallbackInfoReturnable<Boolean> callback) {
        if (io.github.gtterminal.TemplatePieces.walk(w, elements, facing, x, y, z, a, b, c, kind)) {
            callback.setReturnValue("spawnHint".equals(kind));
            return;
        }
        io.github.gtterminal.UltimateWork.observe(elements, w, facing, x, y, z, a, b, c, visitor);
        if (!"survivalBuild".equals(kind) && !"spawnHint".equals(kind)) return;
        Boolean result = TerminalWalk.route(elements, w, facing, x, y, z, a, b, c, visitor, kind);
        if (result != null) callback.setReturnValue(result);
    }
}
