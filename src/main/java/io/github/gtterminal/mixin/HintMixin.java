package io.github.gtterminal.mixin;

import net.minecraft.block.Block;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizon.structurelib.ClientProxy;

import io.github.gtterminal.TerminalPreview;

@Mixin(value = ClientProxy.class, remap = false)
public abstract class HintMixin {

    @Inject(
        method = "hintParticle(Lnet/minecraft/world/World;IIILnet/minecraft/block/Block;I)V",
        at = @At("HEAD"),
        cancellable = true,
        remap = false)
    private void gtterminal$material(World w, int x, int y, int z, Block b, int m, CallbackInfo ci) {
        if (io.github.gtterminal.ColdPreview.block(w, x, y, z, b, m, null)) {
            ci.cancel();
            return;
        }
        TerminalPreview.material(b, m);
    }

    @Inject(
        method = "hintParticleTinted(Lnet/minecraft/world/World;IIILnet/minecraft/block/Block;I[S)V",
        at = @At("HEAD"),
        cancellable = true,
        remap = false)
    private void gtterminal$tinted(World w, int x, int y, int z, Block b, int m, short[] c, CallbackInfo ci) {
        if (io.github.gtterminal.ColdPreview.block(w, x, y, z, b, m, c)) {
            ci.cancel();
            return;
        }
        TerminalPreview.material(b, m);
    }

    @Inject(
        method = "hintParticleTinted(Lnet/minecraft/world/World;III[Lnet/minecraft/util/IIcon;[S)V",
        at = @At("HEAD"),
        cancellable = true,
        remap = false)
    private void gtterminal$cache(World w, int x, int y, int z, IIcon[] icons, short[] tint, CallbackInfo callback) {
        if (io.github.gtterminal.ColdPreview.custom(w) || TerminalPreview.capture(w, x, y, z, icons, tint))
            callback.cancel();
    }
}
