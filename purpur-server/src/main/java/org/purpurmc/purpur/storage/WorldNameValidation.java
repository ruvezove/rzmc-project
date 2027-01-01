package org.purpurmc.purpur.storage;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.regex.Pattern;

public final class WorldNameValidation {
    private static final Pattern WINDOWS_DEVICE = Pattern.compile("(?i)(?:CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[1-9\u00b9\u00b2\u00b3]|LPT[1-9\u00b9\u00b2\u00b3])(?:\\..*)?");

    private WorldNameValidation() {}

    /** Returns null for a valid relative world name, otherwise a diagnostic suitable for startup. */
    public static String error(final String name) {
        if (name.isBlank() || name.codePoints().anyMatch(Character::isISOControl)) {
            return "the world name is empty or contains control characters";
        }
        final Path path;
        try {
            path = Path.of(name);
        } catch (InvalidPathException ignored) {
            return "the world name contains characters unsupported by the host file system";
        }
        if (path.getRoot() != null || path.normalize().toString().isEmpty()) {
            return "use a relative world name inside the configured world container";
        }
        final boolean windows = path.getFileSystem().getSeparator().equals("\\");
        for (final Path component : path) {
            final String part = component.toString();
            if (part.equals("..")) {
                return "parent-directory references are not valid world names";
            }
            if (windows && !part.equals(".") && (part.endsWith(".") || part.endsWith(" ") || WINDOWS_DEVICE.matcher(part).matches())) {
                return "the world name contains a reserved Windows file name";
            }
        }
        return null;
    }
}
