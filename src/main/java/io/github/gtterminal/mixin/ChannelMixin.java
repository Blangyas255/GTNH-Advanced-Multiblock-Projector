package io.github.gtterminal.mixin;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;

import io.github.gtterminal.TerminalItem;

/**
 * A missing numerical channel on this terminal means "inherit the current master".
 * StructureLib warns on reference equality. Supply a real derived stack with exactly
 * that value, sharing the existing tags just like withChannel. Never add a presence
 * flag such as gt_hatch, mutate the hand, or change any other mod's trigger.
 */
@Mixin(value = ChannelDataAccessor.class, remap = false)
public abstract class ChannelMixin {

    @Inject(method = "withChannel", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
    private static void gtterminal$inherit(ItemStack parent, String name, CallbackInfoReturnable<ItemStack> reply) {
        if (parent == null || parent != reply.getReturnValue() || !(parent.getItem() instanceof TerminalItem)) return;
        ItemStack child = new ItemStack(parent.getItem(), parent.stackSize, parent.getItemDamage());
        child.setTagCompound(parent.getTagCompound());
        reply.setReturnValue(child);
    }
}
