package org.purpurmc.purpur.command;

import java.util.function.Predicate;

/** Corrects a mistyped command only when its original label is unknown. */
public final class CommandKeyboardLayout {
    private static final String RU = "ёйцукенгшщзхъфывапролджэячсмитьбюЁЙЦУКЕНГШЩЗХЪФЫВАПРОЛДЖЭЯЧСМИТЬБЮ";
    private static final String EN = "`qwertyuiop[]asdfghjkl;'zxcvbnm,.~QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>";

    private CommandKeyboardLayout() {}

    public static String correct(String command, Predicate<String> registered) {
        int start = command.startsWith("/") ? 1 : 0;
        int end = start;
        while (end < command.length() && !Character.isWhitespace(command.charAt(end))) end++;
        if (end == start) return command;
        String label = command.substring(start, end);
        if (registered.test(label)) return command;
        String translated = translate(label, false);
        if (label.equals(translated) || !registered.test(translated)) return command;
        return command.substring(0, start) + translated + translate(command.substring(end), true);
    }

    private static String translate(String text, boolean preserveQuotes) {
        StringBuilder corrected = new StringBuilder(text.length());
        boolean quoted = false, escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (preserveQuotes && quoted && escaped) {
                escaped = false;
            } else if (preserveQuotes && quoted && c == '\\') {
                escaped = true;
            } else if (preserveQuotes && c == '"') {
                quoted = !quoted;
            } else if (!quoted) {
                int index = RU.indexOf(c);
                if (index >= 0) c = EN.charAt(index);
            }
            corrected.append(c);
        }
        return corrected.toString();
    }
}
