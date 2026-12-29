package io.github.gtterminal.mixin;

import io.github.gtterminal.StructureFootprint;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets="gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase",remap=false)
public abstract class FootprintMixin {
    @Inject(method="buildPiece",at=@At("HEAD"),cancellable=true,require=0,remap=false)
    private void gtterminal$footprint(String name,ItemStack stack,boolean hints,int a,int b,int c,
                                     CallbackInfoReturnable<Boolean> reply){
        if(io.github.gtterminal.TemplatePieces.capture(this,name,stack,hints,a,b,c)
                ||StructureFootprint.capture(this,name,hints,a,b,c))reply.setReturnValue(true);
    }
}
