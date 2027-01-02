package org.rzmc.playit;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;

final class CommandPolicy {
    static final String STATUS_PERMISSION = "rzmc.playit.status";

    private CommandPolicy() {}

    static boolean mayView(CommandSender sender) {
        return sender.isOp() && sender.hasPermission(STATUS_PERMISSION);
    }

    static boolean mayManage(CommandSender sender) {
        return mayView(sender) && sender instanceof ConsoleCommandSender
            && !(sender instanceof RemoteConsoleCommandSender);
    }
}
