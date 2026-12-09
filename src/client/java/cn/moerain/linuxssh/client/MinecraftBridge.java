package cn.moerain.linuxssh.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Java bridge that opens screens without tearing down the current world and
 * shows system toasts.
 *
 * <p>In Minecraft 26.x screen management and the toast manager live on
 * {@code Minecraft.gui}. Calling a method on {@code Minecraft} that merely
 * accepts a single {@link Screen} is unsafe: {@code clearClientLevel(Screen)}
 * matches that shape and tears the current world down, which made the SSH
 * screens exit the save. Always go through {@code gui.setScreen} instead.
 */
public final class MinecraftBridge {

    private MinecraftBridge() {}

    /**
     * Opens a screen on the given Minecraft client instance while staying in the
     * current world.
     */
    public static void setScreen(Minecraft client, Screen screen) {
        if (client == null) {
            return;
        }

        try {
            client.gui.setScreen(screen);
        } catch (Throwable t) {
            System.err.println("[LinuxSSH] Failed to set screen");
            t.printStackTrace();
        }
    }

    /**
     * Adds a SystemToast to the Minecraft client instance.
     */
    public static void addSystemToast(Minecraft client,
                                      SystemToast.SystemToastId id,
                                      Component title,
                                      Component message) {
        if (client == null) {
            return;
        }

        try {
            // 26.4: ToastManager moved from Minecraft to Gui.
            SystemToast.add(client.gui.toastManager(), id, title, message);
        } catch (Throwable t) {
            System.err.println("[LinuxSSH] Failed to add toast");
            t.printStackTrace();
        }
    }
}
