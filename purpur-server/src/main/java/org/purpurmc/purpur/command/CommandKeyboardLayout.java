package org.purpurmc.purpur.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.context.CommandContextBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.Set;

/** Correct a mistyped command without transliterating its user-supplied data. */
public final class CommandKeyboardLayout {
    private static final String RU = "ёйцукенгшщзхъфывапролджэячсмитьбюЁЙЦУКЕНГШЩЗХЪФЫВАПРОЛДЖЭЯЧСМИТЬБЮ";
    private static final String EN = "`qwertyuiop[]asdfghjkl;'zxcvbnm,.~QWERTYUIOP{}ASDFGHJKL:\"ZXCVBNM<>";
    private static final Set<String> TECHNICAL_ARGUMENTS = Set.of(
        "GameModeArgument", "EntityArgument", "GameProfileArgument", "DimensionArgument",
        "IdentifierArgument", "ResourceArgument", "ResourceKeyArgument", "ResourceOrIdArgument",
        "ResourceOrTagArgument", "ResourceOrTagKeyArgument", "ResourceSelectorArgument",
        "BlockStateArgument", "BlockPredicateArgument", "ItemArgument", "ItemPredicateArgument",
        "FunctionArgument", "EntityAnchorArgument", "HeightmapTypeArgument", "ParticleArgument",
        "ObjectiveArgument", "ObjectiveCriteriaArgument", "OperationArgument", "ScoreHolderArgument",
        "ScoreboardSlotArgument", "TeamArgument", "TeamColorArgument", "SlotArgument",
        "SlotsArgument", "SlotSourceArgument", "SwizzleArgument", "TemplateMirrorArgument",
        "TemplateRotationArgument", "UuidArgument", "StringRepresentableArgument"
    );

    private CommandKeyboardLayout() {}

    public static <S> String correct(String command, CommandDispatcher<S> dispatcher, S source) {
        int start = command.startsWith("/") ? 1 : 0;
        int end = tokenEnd(command, start);
        if (end == start) return command;
        String label = command.substring(start, end);
        if (dispatcher.getRoot().getChild(label) != null) return command;
        String translated = translate(label);
        var root = dispatcher.getRoot().getChild(translated);
        if (label.equals(translated) || root == null || !root.canUse(source)) return command;
        String rootOnly = command.substring(0, start) + translated + command.substring(end);
        if (end == command.length()) return rootOnly;

        // Parse with the real command tree and source. If the original arguments already
        // parse (say, msg, titles, plugin text, etc.), keep them byte-for-byte.
        String candidate = rootOnly;
        ParseResults<S> parsed = parse(dispatcher, source, candidate, start);
        for (int attempts = 0; attempts < 16 && parsed.getReader().canRead(); attempts++) {
            int from = parsed.getReader().getCursor();
            while (from < candidate.length() && Character.isWhitespace(candidate.charAt(from))) from++;
            if (from < end || from == candidate.length()
                || (from > 0 && !Character.isWhitespace(candidate.charAt(from - 1)))) return rootOnly;
            int to = tokenEnd(candidate, from);
            String token = candidate.substring(from, to);
            if (!plainToken(token)) return rootOnly;
            String fixed = translate(token);
            if (fixed.equals(token) || !plainToken(fixed)) return rootOnly;
            String next = candidate.substring(0, from) + fixed + candidate.substring(to);
            ParseResults<S> repaired = parse(dispatcher, source, next, start);
            if (repaired.getReader().getCursor() <= from || !technicalNode(repaired, from, to)) return rootOnly;
            candidate = next;
            parsed = repaired;
        }
        // Do not apply a partially repaired argument list.
        return !parsed.getReader().canRead() && parsed.getContext().getLastChild().getCommand() != null
            ? candidate : rootOnly;
    }

    private static <S> ParseResults<S> parse(CommandDispatcher<S> dispatcher, S source, String command, int start) {
        StringReader reader = new StringReader(command);
        reader.setCursor(start);
        return dispatcher.parse(reader, source);
    }

    private static boolean technicalNode(ParseResults<?> parsed, int from, int to) {
        for (CommandContextBuilder<?> context = parsed.getContext(); context != null; context = context.getChild()) {
            for (var node : context.getNodes()) {
                if (node.getRange().getStart() != from || node.getRange().getEnd() != to) continue;
                if (node.getNode() instanceof LiteralCommandNode<?>) return true;
                if (node.getNode() instanceof ArgumentCommandNode<?, ?> argument) {
                    var type = argument.getType().getClass();
                    return type.getPackageName().equals("net.minecraft.commands.arguments")
                        && TECHNICAL_ARGUMENTS.contains(type.getSimpleName());
                }
            }
        }
        return false;
    }

    private static int tokenEnd(String text, int start) {
        int end = start;
        while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
        return end;
    }

    private static boolean plainToken(String token) {
        if (token.isEmpty()) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == ':' || c == '-' || c == '.' || c == '/')) return false;
        }
        return true;
    }

    private static String translate(String text) {
        StringBuilder corrected = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int index = RU.indexOf(c);
            corrected.append(index < 0 ? c : EN.charAt(index));
        }
        return corrected.toString();
    }
}
