package org.rzmc.playit;

import java.util.List;
import java.util.Locale;

/** Pure tab suggestions; management choices remain console-only. */
final class CommandSuggestions {
    private CommandSuggestions() {}
    static List<String> suggest(String[] args, boolean manage) {
        if (args.length == 0) return List.of();
        List<String> candidates;
        if (args.length == 1) {
            candidates = manage
                ? List.of("help", "status", "transport-status", "claim", "start", "stop", "unlink", "autostart", "attach", "detach")
                : List.of("help", "status", "transport-status", "claim", "autostart", "attach", "detach");
        } else if (args.length == 2) {
            candidates = switch (args[0].toLowerCase(Locale.ROOT)) {
                case "claim" -> manage ? List.of("status", "cancel") : List.of("status");
                case "unlink" -> manage ? List.of("confirm", "cancel") : List.of();
                case "stop" -> manage ? List.of("agent", "controller") : List.of();
                case "autostart" -> manage ? List.of("toggle", "on", "off", "status") : List.of("status");
                default -> List.of();
            };
        } else return List.of();
        String prefix = args[args.length-1].toLowerCase(Locale.ROOT);
        return candidates.stream().filter(value -> value.startsWith(prefix)).toList();
    }
}
