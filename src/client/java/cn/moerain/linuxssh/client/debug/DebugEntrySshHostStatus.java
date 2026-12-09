package cn.moerain.linuxssh.client.debug;

import cn.moerain.linuxssh.Linuxssh;
import com.jcraft.jsch.Session;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugGroups;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import org.jspecify.annotations.Nullable;

/**
 * Display SSH Host Status in Debug Screen
 * eg. CPU Mem and Disk etc.
 *
 * <p>
 * This entry shows the status of the SSH host only when the local player has an active SSH session.
 * Data is read from a lightweight cache if available; otherwise a short placeholder is displayed.
 * </p>
 */
public class DebugEntrySshHostStatus {

    private static final long STATUS_CACHE_TTL_MS = 5000L;

    private static volatile CachedStatus cachedStatus = CachedStatus.empty();
    private static volatile long lastRefreshAttemptMs = 0L;

    public static void appendStatusLines(List<String> lines) {
        Minecraft minecraft = getMinecraft();
        if (minecraft == null || minecraft.player == null) {
            return;
        }

        UUID uuid = minecraft.player.getUUID();
        Session session = Linuxssh.activeSessions.get(uuid);

        if (session == null || !session.isConnected()) {
            return;
        }

        lines.add("SSH Host Status: connected");

        CachedStatus status = cachedStatus;
        if (status.isExpired()) {
            maybeRefreshAsync(session);
        }

        if (status.host != null && !status.host.isBlank()) {
            lines.add("  Host: " + status.host);
        }

        if (status.username != null && !status.username.isBlank()) {
            lines.add("  User: " + status.username);
        }

        if (status.cpu != null && !status.cpu.isBlank()) {
            lines.add("  CPU: " + status.cpu);
        } else {
            lines.add("  CPU: collecting...");
        }

        if (status.memory != null && !status.memory.isBlank()) {
            lines.add("  Mem: " + status.memory);
        } else {
            lines.add("  Mem: collecting...");
        }

        if (status.disk != null && !status.disk.isBlank()) {
            lines.add("  Disk: " + status.disk);
        } else {
            lines.add("  Disk: collecting...");
        }

        if (status.load != null && !status.load.isBlank()) {
            lines.add("  Load: " + status.load);
        }

        if (status.updatedAtMs > 0L) {
            long ageSec = Math.max(0L, (System.currentTimeMillis() - status.updatedAtMs) / 1000L);
            lines.add("  Updated: " + ageSec + "s ago");
        }
    }

    /**
     * Appends the SSH status block to the F3 debug screen groups.
     */
    public static void addToDisplayer(DebugScreenDisplayer displayer) {
        List<String> lines = new ArrayList<>();
        appendStatusLines(lines);
        if (!lines.isEmpty()) {
            displayer.addToGroup(DebugGroups.MISC, lines);
        }
    }

    private static void maybeRefreshAsync(Session session) {
        long now = System.currentTimeMillis();
        if (now - lastRefreshAttemptMs < STATUS_CACHE_TTL_MS) {
            return;
        }
        lastRefreshAttemptMs = now;

        new Thread(() -> {
            try {
                CachedStatus fresh = queryStatus(session);
                cachedStatus = fresh;
            } catch (Exception e) {
                cachedStatus = CachedStatus.error("unavailable");
            }
        }).start();
    }

    private static CachedStatus queryStatus(Session session) {
        String host = safeGetSessionString(session, "getHost", "host");
        String username = safeGetSessionString(session, "getUserName", "username", "getUsername");

        String cpu = "";
        String memory = "";
        String disk = "";
        String load = "";

        String[] commands = new String[] {
            "bash -lc 'top -bn1 | grep \"Cpu(s)\" | head -n 1'",
            "bash -lc 'free -h | sed -n \"2p\"'",
            "bash -lc 'df -h / | tail -n 1'",
            "bash -lc 'cat /proc/loadavg'"
        };

        List<String> outputs = new ArrayList<>();
        for (String command : commands) {
            String out = executeRemoteCommand(session, command);
            outputs.add(out == null ? "" : out.trim());
        }

        cpu = parseCpu(outputs.get(0));
        memory = parseMemory(outputs.get(1));
        disk = parseDisk(outputs.get(2));
        load = parseLoad(outputs.get(3));

        return new CachedStatus(host, username, cpu, memory, disk, load, System.currentTimeMillis());
    }

    @Nullable
    private static String executeRemoteCommand(Session session, String command) {
        try {
            Object channel = session.openChannel("exec");
            if (channel == null) {
                return null;
            }

            Method setCommand = channel.getClass().getMethod("setCommand", String.class);
            setCommand.invoke(channel, command);

            Method connect = findMethod(channel.getClass(), "connect", int.class);
            if (connect != null) {
                connect.invoke(channel, 5000);
            } else {
                Method connectNoArg = channel.getClass().getMethod("connect");
                connectNoArg.invoke(channel);
            }

            Method getInputStream = channel.getClass().getMethod("getInputStream");
            java.io.InputStream inputStream = (java.io.InputStream) getInputStream.invoke(channel);

            byte[] buffer = inputStream.readAllBytes();
            String result = new String(buffer, java.nio.charset.StandardCharsets.UTF_8);

            try {
                Method disconnect = channel.getClass().getMethod("disconnect");
                disconnect.invoke(channel);
            } catch (Throwable ignored) {
            }

            return result;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static String parseCpu(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    @Nullable
    private static String parseMemory(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized;
    }

    @Nullable
    private static String parseDisk(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized;
    }

    @Nullable
    private static String parseLoad(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length >= 3) {
            return parts[0] + " " + parts[1] + " " + parts[2];
        }
        return text.trim();
    }

    @Nullable
    private static String safeGetSessionString(Session session, String... methodNames) {
        for (String methodName : methodNames) {
            try {
                Method m = session.getClass().getMethod(methodName);
                Object value = m.invoke(session);
                if (value != null) {
                    return String.valueOf(value);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    @Nullable
    private static Method findMethod(Class<?> type, String name, Class<?>... paramTypes) {
        try {
            Method method = type.getMethod(name, paramTypes);
            if (Modifier.isPublic(method.getModifiers())) {
                return method;
            }
            return method;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    @Nullable
    private static Minecraft getMinecraft() {
        try {
            return Minecraft.getInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private record CachedStatus(@Nullable String host, @Nullable String username, @Nullable String cpu,
                                @Nullable String memory, @Nullable String disk, @Nullable String load,
                                long updatedAtMs) {

        static CachedStatus empty() {
                return new CachedStatus(null, null, null, null, null, null, 0L);
            }

            static CachedStatus error(String message) {
                return new CachedStatus(null, null, message, message, message, message, System.currentTimeMillis());
            }

            boolean isExpired() {
                return updatedAtMs <= 0L || System.currentTimeMillis() - updatedAtMs > STATUS_CACHE_TTL_MS;
            }
        }
}
