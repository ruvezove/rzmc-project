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

    private static String translate(String text, boolean preserveLiteral) {
        StringBuilder corrected = new StringBuilder(text.length());
        char quote = 0;
        boolean escaped = false;
        int nested = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (preserveLiteral && quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
            } else if (preserveLiteral && (c == '"' || c == '\'')) {
                quote = c;
            } else if (preserveLiteral && (c == '{' || c == '[')) {
                nested++;
            } else if (preserveLiteral && (c == '}' || c == ']') && nested > 0) {
                nested--;
            } else if (nested == 0) {
                int index = RU.indexOf(c);
                if (index >= 0) c = EN.charAt(index);
            }
            corrected.append(c);
        }
        return corrected.toString();
    }
}
