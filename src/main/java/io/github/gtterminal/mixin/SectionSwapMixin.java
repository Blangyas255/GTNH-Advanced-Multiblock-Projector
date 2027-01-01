package io.github.gtterminal.mixin;

import java.util.ArrayList;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import io.github.gtterminal.SectionSwap;

@Pseudo
@Mixin(targets = "org.embeddedt.embeddium.impl.render.chunk.RenderSectionManager", remap = false)
public abstract class SectionSwapMixin {

    @Unique
    private SectionSwap gtterminal$batch;
    @Unique
    private boolean gtterminal$closing;

    @Inject(method = "tickVisibleRenders()V", at = @At("HEAD"), require = 0, remap = false)
    private void gtterminal$visibility(CallbackInfo ci) {
        if (!gtterminal$closing && gtterminal$batch != null) gtterminal$batch.beforeDraw(this);
    }

    @Inject(method = "destroy()V", at = @At("HEAD"), require = 0, remap = false)
    private void gtterminal$release(CallbackInfo ci) {
        gtterminal$closing = true;
    }

    @Inject(method = "collectChunkBuildResults()Ljava/util/ArrayList;", at = @At("RETURN"), require = 0, remap = false)
    private void gtterminal$swap(CallbackInfoReturnable<ArrayList<Object>> ci) {
        if (gtterminal$batch == null) gtterminal$batch = new SectionSwap();
        gtterminal$batch.collect(this, ci.getReturnValue(), gtterminal$closing);
    }
}
