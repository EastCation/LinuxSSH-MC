package cn.moerain.linuxssh.mixin.client;

import cn.moerain.linuxssh.client.debug.DebugEntrySshHostStatus;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft 26.4 rewrote the F3 debug screen around
 * {@link net.minecraft.client.gui.components.debug.DebugScreenEntry}.
 * The per-frame {@link DebugScreenDisplayer} is created inside
 * {@code DebugScreenOverlay.extractRenderState}; hooking the first entry
 * display call lets us append the SSH status block to the debug groups
 * without registering a new entry.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenOverlayMixin {

    @Inject(
        method = "extractRenderState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntry;display(Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/chunk/LevelChunk;)V",
            ordinal = 0
        )
    )
    private void linuxssh$appendStatus(GuiGraphicsExtractor graphics,
                                       CallbackInfo ci,
                                       @Local DebugScreenDisplayer displayer) {
        DebugEntrySshHostStatus.addToDisplayer(displayer);
    }
}
