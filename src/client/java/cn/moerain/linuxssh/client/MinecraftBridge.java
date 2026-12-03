package cn.moerain.linuxssh.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Java bridge that opens screens without tearing down the current world and
 * uses reflection to access the toast manager across Minecraft API renames.
 */
public final class MinecraftBridge {

    private MinecraftBridge() {}

    private static volatile Object cachedToastManager;
    private static volatile Method cachedAddToastMethod;

    /**
     * Opens a screen on the given Minecraft client instance while staying in the
     * current world.
     *
     * <p>In Minecraft 26.3 screen management moved from {@link Minecraft} to
     * {@code Minecraft.gui}. Calling a method on {@code Minecraft} that merely
     * accepts a single {@link Screen} is unsafe: {@code clearClientLevel(Screen)}
     * matches that shape and tears the current world down, which made the SSH
     * screens exit the save. Always go through {@code gui.setScreen} instead.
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
     * Uses reflection to find the correct toast manager field and method.
     */
    public static void addSystemToast(Minecraft client,
                                      SystemToast.SystemToastId id,
                                      Component title,
                                      Component message) {
        try {
            Object toastMgr = getToastManager(client);
            if (toastMgr == null) {
                System.err.println("[LinuxSSH] Could not find toast manager");
                return;
            }

            if (cachedAddToastMethod == null) {
                // Try common method names on the toast manager
                String[] addToastCandidates = {"addToast", "add", "showToast", "m_94924_"};
                for (String name : addToastCandidates) {
                    try {
                        for (Method m : toastMgr.getClass().getMethods()) {
                            if (m.getName().equals(name) && m.getParameterCount() == 1) {
                                m.setAccessible(true);
                                cachedAddToastMethod = m;
                                break;
                            }
                        }
                        if (cachedAddToastMethod != null) break;
                    } catch (Exception ignored) {
                    }
                }

                // Scan all methods that accept a Toast-like parameter
                if (cachedAddToastMethod == null) {
                    for (Method m : toastMgr.getClass().getMethods()) {
                        if (m.getParameterCount() == 1
                                && m.getReturnType() == void.class) {
                            Class<?> paramType = m.getParameterTypes()[0];
                            if (paramType.getSimpleName().contains("Toast")
                                    || paramType.isAssignableFrom(SystemToast.class)) {
                                m.setAccessible(true);
                                cachedAddToastMethod = m;
                                System.out.println("[LinuxSSH] Found addToast method via scan: " + m.getName());
                                break;
                            }
                        }
                    }
                }
            }

            if (cachedAddToastMethod != null) {
                cachedAddToastMethod.invoke(toastMgr, new SystemToast(id, title, message));
            } else {
                System.err.println("[LinuxSSH] Could not find addToast method on toast manager");
            }
        } catch (Exception e) {
            System.err.println("[LinuxSSH] Failed to add toast via reflection");
            e.printStackTrace();
        }
    }

    private static Object getToastManager(Minecraft client) throws Exception {
        if (cachedToastManager != null) return cachedToastManager;

        // Try known field names
        String[] fieldCandidates = {
                "toastManager", "toast_manager", "toasts", "toastManagerInstance",
                "f_91013_", "f_90997_"
        };

        for (String name : fieldCandidates) {
            try {
                Field f = Minecraft.class.getDeclaredField(name);
                f.setAccessible(true);
                cachedToastManager = f.get(client);
                return cachedToastManager;
            } catch (NoSuchFieldException ignored) {
            }
        }

        // Scan all fields for ToastManager type
        for (Field f : Minecraft.class.getDeclaredFields()) {
            Class<?> type = f.getType();
            if (type.getSimpleName().contains("ToastManager") || type.getSimpleName().contains("ToastQueue")) {
                f.setAccessible(true);
                cachedToastManager = f.get(client);
                System.out.println("[LinuxSSH] Found toast manager field via scan: " + f.getName());
                return cachedToastManager;
            }
        }

        // Try getter methods
        String[] getterCandidates = {"getToastManager", "toastManager", "getToasts"};
        for (String name : getterCandidates) {
            try {
                Method m = Minecraft.class.getMethod(name);
                m.setAccessible(true);
                cachedToastManager = m.invoke(client);
                return cachedToastManager;
            } catch (NoSuchMethodException ignored) {
            }
        }

        // Scan all no-arg methods returning a Toast-related type
        for (Method m : Minecraft.class.getMethods()) {
            if (m.getParameterCount() == 0) {
                Class<?> returnType = m.getReturnType();
                if (returnType.getSimpleName().contains("ToastManager") || returnType.getSimpleName().contains("ToastQueue")) {
                    m.setAccessible(true);
                    cachedToastManager = m.invoke(client);
                    System.out.println("[LinuxSSH] Found toast manager via method scan: " + m.getName());
                    return cachedToastManager;
                }
            }
        }

        return null;
    }
}