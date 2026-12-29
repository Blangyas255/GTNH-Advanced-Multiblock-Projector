package io.github.gtterminal.mixin;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.gtterminal.MachineUpdates;

@Pseudo
@Mixin(targets = "gregtech.api.threads.RunnableUpdateManager", remap = false)
public abstract class SeedMixin {

    @Inject(
        method = "setMachineUpdateValues(Lnet/minecraft/world/World;III)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0,
        remap = false)
    private void gtterminal$collect(World w, int x, int y, int z, CallbackInfo ci) {
        if (MachineUpdates.queue(this, w, x, y, z)) ci.cancel();
    }
}
