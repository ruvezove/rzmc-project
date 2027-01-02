package org.rzmc.playit.internal;

import java.lang.reflect.Method;
import java.util.Set;
import org.bukkit.Server;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;

/** Optional, pinned AuthMe integration. Unknown versions, configuration or lifecycle fail closed. */
final class OfflineAuthMeAdmission {
    private static final String AUTHME = "fr.xephi.authme.";
    private static final String VERSION = "6.1.0-b2795";
    private static final Set<String> LOGIN_COMMANDS = Set.of("/login", "/l", "/log");

    private OfflineAuthMeAdmission() {}

    static boolean ready(Server server, boolean requireRegisteredPlayer) {
        try {
            if (!server.hasWhitelist() || !server.isWhitelistEnforced() || server.isStopping()
                    || !"127.0.0.1".equals(server.getIp())) return false;
            Plugin plugin = server.getPluginManager().getPlugin("AuthMe");
            if (plugin == null || !plugin.isEnabled()
                    || !(AUTHME + "AuthMe").equals(plugin.getClass().getName())
                    || !VERSION.equals(plugin.getDescription().getVersion())
                    || !server.getOperators().isEmpty()) return false;
            var registered = HandlerList.getRegisteredListeners(plugin);
            boolean login = registered.stream().anyMatch(l ->
                (AUTHME + "listener.PaperLoginValidationListener").equals(l.getListener().getClass().getName()));
            boolean dialog = registered.stream().anyMatch(l ->
                (AUTHME + "listener.PaperDialogFlowListener").equals(l.getListener().getClass().getName()));
            if (!login || !dialog) return false;
            // Inspect the actual running settings object, not a separate YAML file or a claimed flag.
            var field = plugin.getClass().getDeclaredField("settings");
            if (!field.trySetAccessible()) return false;
            Object settings = field.get(plugin);
            if (settings == null) return false;
            var loader = plugin.getClass().getClassLoader();
            Class<?> property = Class.forName("ch.jalu.configme.properties.Property", false, loader);
            Method get = settings.getClass().getMethod("getProperty", property);
            if (!equals(get, settings, loader, "RegistrationSettings", "FORCE", true)
                    || !equals(get, settings, loader, "RegistrationSettings", "IS_ENABLED", false)
                    || !equals(get, settings, loader, "RegistrationSettings", "USE_PREJOIN_DIALOG_UI", true)
                    || !equals(get, settings, loader, "RegistrationSettings", "PRE_JOIN_DIALOG_ALLOW_CLOSE_WITH_ESCAPE", false)
                    || !equals(get, settings, loader, "RegistrationSettings", "PRE_JOIN_LOGIN_CANCEL_KICKS", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "KICK_NON_REGISTERED", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "KICK_ON_WRONG_PASSWORD", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "FORCE_SINGLE_SESSION", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "ALLOW_CHAT", false)
                    || !equals(get, settings, loader, "RestrictionSettings", "ALLOW_UNAUTHED_MOVEMENT", false)
                    || !equals(get, settings, loader, "RestrictionSettings", "PROTECT_INVENTORY_BEFORE_LOGIN", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "DENY_TABCOMPLETE_BEFORE_LOGIN", true)
                    || !equals(get, settings, loader, "RestrictionSettings", "UNRESTRICTED_NAMES", Set.of())
                    || !equals(get, settings, loader, "RestrictionSettings", "UNRESTRICTED_INVENTORIES", Set.of())
                    || !equals(get, settings, loader, "PluginSettings", "SESSIONS_ENABLED", false)
                    || !equals(get, settings, loader, "HooksSettings", "BUNGEECORD", false)
                    || !equals(get, settings, loader, "PremiumSettings", "ENABLE_PREMIUM", false)
                    || !equals(get, settings, loader, "SecuritySettings", "STOP_SERVER_ON_PROBLEM", true)
                    || !equals(get, settings, loader, "SecuritySettings", "TEMPBAN_ON_MAX_LOGINS", true)) return false;
            Object commands = read(get, settings, loader, "RestrictionSettings", "ALLOW_COMMANDS");
            if (!(commands instanceof Set<?> allowed) || !LOGIN_COMMANDS.containsAll(allowed)) return false;
            Object hash = read(get, settings, loader, "SecuritySettings", "PASSWORD_HASH");
            if (!(hash instanceof Enum<?> algorithm) || !"BCRYPT".equals(algorithm.name())) return false;
            Object rounds = read(get, settings, loader, "HooksSettings", "BCRYPT_LOG2_ROUND");
            Object length = read(get, settings, loader, "SecuritySettings", "MIN_PASSWORD_LENGTH");
            if (!(rounds instanceof Integer r) || r < 12 || !(length instanceof Integer n) || n < 12) return false;
            Class<?> api = Class.forName(AUTHME + "api.v3.AuthMeApi", false, loader);
            Object instance = api.getMethod("getInstance").invoke(null);
            if (instance == null || api.getMethod("getPlugin").invoke(instance) != plugin) return false;
            if (!requireRegisteredPlayer) return true;
            Method isRegistered = api.getMethod("isRegistered", String.class);
            for (var player : server.getWhitelistedPlayers()) {
                String name = player.getName();
                if (name != null && Boolean.TRUE.equals(isRegistered.invoke(instance, name))) return true;
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return false;
        }
    }

    private static boolean equals(Method get, Object settings, ClassLoader loader, String holder,
                                  String name, Object expected) throws ReflectiveOperationException {
        return expected.equals(read(get, settings, loader, holder, name));
    }

    private static Object read(Method get, Object settings, ClassLoader loader, String holder, String name)
            throws ReflectiveOperationException {
        Class<?> type = Class.forName(AUTHME + "settings.properties." + holder, false, loader);
        return get.invoke(settings, type.getField(name).get(null));
    }
}
