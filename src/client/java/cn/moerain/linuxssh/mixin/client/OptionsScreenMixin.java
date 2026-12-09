package cn.moerain.linuxssh.mixin.client;

import cn.moerain.linuxssh.client.MinecraftBridge;
import cn.moerain.linuxssh.client.config.LinuxsshConfigScreen;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds the LinuxSSH settings as a regular entry inside the vanilla options grid
 * instead of placing a loose button next to the settings screen.
 */
@Mixin(OptionsScreen.class)
public abstract class OptionsScreenMixin extends Screen {
    @Shadow
    @Final
    private HeaderAndFooterLayout layout;

    protected OptionsScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void linuxssh$addSettingsEntry(CallbackInfo ci) {
        final Screen self = this;

        AtomicReference<GridLayout> gridRef = new AtomicReference<>();
        this.layout.visitChildren(element -> {
            if (element instanceof GridLayout grid) {
                gridRef.set(grid);
            }
        });

        GridLayout grid = gridRef.get();
        if (grid == null) {
            return;
        }

        Button sshSettings = Button.builder(
            Component.translatable("linuxssh.config.button"),
            button -> MinecraftBridge.setScreen(
                Minecraft.getInstance(),
                LinuxsshConfigScreen.create(self)
            )
        ).width(Button.DEFAULT_WIDTH).build();

        // Minecraft 26.4 lays the vanilla options out in a two-column grid.
        // Count the existing cells and append into the next free slot instead
        // of hardcoding a row/column pair that shifts between versions.
        final int[] cellCount = {0};
        grid.visitChildren(element -> cellCount[0]++);
        final int columns = 2;
        grid.addChild(sshSettings, cellCount[0] / columns, cellCount[0] % columns);
        this.addRenderableWidget(sshSettings);
        this.layout.arrangeElements();
    }
}
