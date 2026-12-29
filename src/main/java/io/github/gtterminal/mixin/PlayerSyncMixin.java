package io.github.gtterminal.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.gtnewhorizon.structurelib.util.InventoryIterable;

import io.github.gtterminal.TerminalWalk;

/**
 * StructureLib 1.4.47 main-inventory provider: its callback only sends a container update.
 * Other inventories and non-terminal actions always keep their original sync behaviour.
 */
@Pseudo
@Mixin(targets = "com.gtnewhorizon.structurelib.util.InventoryUtility$1", remap = false)
public abstract class PlayerSyncMixin {

    @Inject(
        method = "markDirty(Lcom/gtnewhorizon/structurelib/util/InventoryIterable;)V",
        at = @At("HEAD"),
        cancellable = true,
        remap = false,
        require = 0)
    private void gtterminal$sync(InventoryIterable<?> inv, CallbackInfo ci) {
        if (TerminalWalk.deferSync(inv.getInventory())) ci.cancel();
    }
}
