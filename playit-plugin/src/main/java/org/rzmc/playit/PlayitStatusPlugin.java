package org.rzmc.playit;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.event.server.ServerLoadEvent;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.util.concurrent.TimeUnit;
import org.rzmc.playit.internal.ExperimentalPlayitTunnelService;
import org.rzmc.playit.internal.ExperimentalPlayitEnrollment;

public final class PlayitStatusPlugin extends JavaPlugin implements Listener {
    private static final String TUNNEL_WARNING = "Внимание: вы используете публичный туннель Playit на свой страх и риск. За авторизацию и защиту игрового сервера отвечает его владелец.";
    private static final String USAGE =
        "Команды: /playit <status|transport-status|attach|detach|claim|claim status|claim cancel|"
        + "start|stop agent|stop controller|rmkey|autostart [toggle|on|off|status]>";

    private StatusProbe session;
    private OwnedProviderControl<ExperimentalPlayitTunnelService> control;
    private EnrollmentControl<ExperimentalPlayitEnrollment> enrollment;
    private BukkitTask handoff;
    private BukkitTask keyRemoval;

    @Override
    public void onEnable() {
        getLogger().warning(TUNNEL_WARNING);
        saveDefaultConfig();
        session = new StatusProbe(this, getServer().getServicesManager(),
            getConfig().getBoolean("enabled", false));
        control = new OwnedProviderControl<>(this, getServer().getServicesManager(),
            () -> ExperimentalPlayitTunnelService.create(getServer()), ExperimentalPlayitTunnelService::start);
        enrollment = new EnrollmentControl<>(() -> ExperimentalPlayitEnrollment.create(getServer()),
            ExperimentalPlayitEnrollment::beginClaim, ExperimentalPlayitEnrollment::status,
            ExperimentalPlayitEnrollment::stop,
            () -> ExperimentalPlayitEnrollment.localCredentialStatus(getServer()));
        getServer().getPluginManager().registerEvents(this, this);
        // Both factories and service registration are lazy. No account/transport action at startup.
    }

    @Override
    public void onDisable() {
        cancelKeyRemoval();
        cancelHandoff();
        if (session != null) {
            session.disable();
            session = null;
        }
        if (control != null) {
            // Core stop is asynchronous: release only the provider we own.
            if (!control.close()) {
                getLogger().warning("Не удалось запросить остановку игрового агента Playit.");
            }
            control = null;
        }
        if (enrollment != null) {
            if (!enrollment.close()) {
                getLogger().warning("Не удалось запросить остановку контроллера Playit.");
            }
            enrollment = null;
        }
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        if (event.getType() == ServerLoadEvent.LoadType.STARTUP && getConfig().getBoolean("autostart", false)) {
            requestGameStart(getServer().getConsoleSender());
        }
    }

    @EventHandler
    public void onServiceUnregister(ServiceUnregisterEvent event) {
        if (session != null) {
            session.serviceUnregistered(event.getProvider());
        }
        if (control != null) {
            control.serviceUnregistered(event.getProvider());
        }
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if ("AuthMe".equals(event.getPlugin().getName()) && !getServer().getOnlineMode() && control != null) {
            cancelHandoff();
            control.stop();
        }
        if (session != null) {
            session.ownerDisabled(event.getPlugin());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("playit") && !command.getName().equalsIgnoreCase("rzmc-playit")) {
            return false;
        }
        if (!CommandPolicy.mayView(sender)) {
            sender.sendMessage("Недостаточно прав для команд Playit.");
            return true;
        }
        if (args.length == 0 || session == null || control == null || enrollment == null) {
            sender.sendMessage(USAGE);
            return true;
        }

        if (keyRemoval != null) {
            sender.sendMessage("Удаление ключа Playit выполняется.");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("rmkey")) {
            if (!isActualLocalConsole(sender) || System.console() == null) {
                sender.sendMessage("Удаление ключа доступно только физической консоли.");
                return true;
            }
            requestKeyRemoval((ConsoleCommandSender) sender);
            return true;
        }
        if (args[0].equalsIgnoreCase("autostart")) {
            return autostartCommand(sender, args);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("stop")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Остановить агент может только локальная консоль.");
                return true;
            }
            if (args[1].equalsIgnoreCase("agent")) {
                cancelHandoff();
                sender.sendMessage("Игровой агент: " + control.stop().name());
            } else if (args[1].equalsIgnoreCase("controller")) {
                sender.sendMessage("Контроллер: " + enrollment.cancel().name());
            } else {
                sender.sendMessage(USAGE);
            }
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("claim") && args[1].equalsIgnoreCase("status")) {
            sender.sendMessage("Регистрация Playit: " + enrollment.status().name());
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("claim") && args[1].equalsIgnoreCase("cancel")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Отменить регистрацию может только локальная консоль.");
                return true;
            }
            sender.sendMessage("Регистрация Playit: " + enrollment.cancel().name());
            return true;
        }
        if (args[0].equalsIgnoreCase("start") || args[0].equalsIgnoreCase("claim")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Запросить действие Playit может только локальная консоль.");
                return true;
            }
            boolean claim = args[0].equalsIgnoreCase("claim");
            boolean reviewed = args.length == 2 && args[1].equals("reviewed-loopback-policy");
            if (args.length != 1 && !reviewed) {
                sender.sendMessage(USAGE);
                return true;
            }

            boolean enabled = getConfig().getBoolean("enabled", false);
            boolean testOptIn = getConfig().getBoolean("allow-experimental-loopback-test", false);
            if (args[0].equalsIgnoreCase("claim")) {
                if (handoff != null) {
                    sender.sendMessage("Идёт переключение на игровой агент.");
                    return true;
                }
                EnrollmentControl.State state = enrollment.claim((ConsoleCommandSender) sender,
                    enabled, testOptIn, true, TestPolicy.enrollmentEligible(getServer()), control.canBeginEnrollment());
                sender.sendMessage("Регистрация Playit: " + state.name());
            } else {
                requestGameStart(sender);
            }
            return true;
        }

        if (args.length != 1) {
            sender.sendMessage(USAGE);
            return true;
        }
        if (args[0].equalsIgnoreCase("claim-status")) {
            sender.sendMessage("Регистрация Playit: " + enrollment.status().name());
            return true;
        }
        if (args[0].equalsIgnoreCase("cancel-claim")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Отменить регистрацию может только локальная консоль.");
                return true;
            }
            sender.sendMessage("Регистрация Playit: " + enrollment.cancel().name());
            return true;
        }

        StatusProbe.State state;
        if (args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("Связь с ядром Playit: " + session.attachmentStatus().name());
            return true;
        } else if (args[0].equalsIgnoreCase("transport-status")) {
            if (handoff != null) {
                sender.sendMessage("Игровой транспорт Playit: HANDOFF_PENDING");
                return true;
            }
            state = session.status();
        } else if (args[0].equalsIgnoreCase("attach")) {
            state = session.attach();
        } else if (args[0].equalsIgnoreCase("detach")) {
            state = session.detach();
        } else if (args[0].equalsIgnoreCase("stop")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Остановить игровой агент может только локальная консоль.");
                return true;
            }
            cancelHandoff();
            state = control.stop();
        } else {
            sender.sendMessage(USAGE);
            return true;
        }
        sender.sendMessage("Игровой транспорт Playit: " + state.name());
        return true;
    }

    private void requestKeyRemoval(ConsoleCommandSender sender) {
        cancelHandoff();
        control.stop();
        enrollment.cancel();
        if (finishKeyRemoval(sender)) return;
        sender.sendMessage("Ожидание остановки агента и контроллера Playit.");
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        keyRemoval = getServer().getScheduler().runTaskTimer(this, () -> {
            if (System.nanoTime() >= deadline) {
                cancelKeyRemoval();
                sender.sendMessage("Ключ не удалён: остановка Playit не подтверждена.");
            } else if (finishKeyRemoval(sender)) {
                cancelKeyRemoval();
            }
        }, 1L, 20L);
    }

    private boolean finishKeyRemoval(ConsoleCommandSender sender) {
        if (!control.canBeginEnrollment() || !enrollment.canStartTransport()) return false;
        var result = ExperimentalPlayitEnrollment.removeLocalKey(getServer(), sender);
        switch (result) {
            case BUSY -> { return false; }
            case REMOVED, ABSENT -> {
                enrollment.forgetStoppedEnrollment();
                session.detach();
                sender.sendMessage(result == ExperimentalPlayitEnrollment.KeyRemoval.REMOVED
                    ? "Локальный ключ Playit удалён." : "Локальный ключ Playit отсутствует.");
            }
            case BLOCKED -> sender.sendMessage("Удаление ключа Playit заблокировано.");
            case ERROR_KEY_STORAGE -> sender.sendMessage("Не удалось удалить локальный ключ Playit.");
        }
        return true;
    }

    private void cancelKeyRemoval() {
        BukkitTask pending = keyRemoval;
        keyRemoval = null;
        if (pending != null) pending.cancel();
    }

    private boolean autostartCommand(CommandSender sender, String[] args) {
        if (args.length > 2) {
            sender.sendMessage(USAGE);
            return true;
        }
        String option = args.length == 1 ? "toggle" : args[1].toLowerCase(java.util.Locale.ROOT);
        boolean current = getConfig().getBoolean("autostart", false);
        if ("status".equals(option)) {
            sender.sendMessage("Автозапуск: " + (current ? "ВКЛЮЧЁН" : "ВЫКЛЮЧЕН"));
            return true;
        }
        if (!isActualLocalConsole(sender)) {
            sender.sendMessage("Изменить автозапуск может только локальная консоль.");
            return true;
        }
        boolean next;
        switch (option) {
            case "toggle" -> next = !current;
            case "on" -> next = true;
            case "off" -> next = false;
            default -> { sender.sendMessage(USAGE); return true; }
        }
        getConfig().set("autostart", next);
        saveConfig();
        sender.sendMessage("Автозапуск: " + (next ? "ВКЛЮЧЁН" : "ВЫКЛЮЧЕН"));
        if (next && control.canBeginEnrollment()) requestGameStart(sender);
        if (!next) cancelHandoff();
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!CommandPolicy.mayView(sender)) return List.of();
        return CommandSuggestions.suggest(args, isActualLocalConsole(sender));
    }

    /** Control session is stopped first; actual game policy is rechecked before starting. */
    private void requestGameStart(CommandSender sender) {
        sender.sendMessage(TUNNEL_WARNING);
        if (!gameStartAllowed()) {
            sender.sendMessage("Игровой транспорт Playit: START_BLOCKED");
            if (!getServer().getOnlineMode() && !ExperimentalPlayitTunnelService.gameAdmissionReady(getServer())) {
                sender.sendMessage("Offline-mode: требуется активный AuthMe и зарегистрированный игрок из белого списка.");
            }
            return;
        }
        if (handoff != null) {
            sender.sendMessage("Игровой транспорт Playit: HANDOFF_PENDING");
            return;
        }
        if (enrollment.canStartTransport()) {
            startGameNow(sender);
            return;
        }
        EnrollmentControl.State state = enrollment.status();
        if (state != EnrollmentControl.State.CONTROL_REGISTERED && state != EnrollmentControl.State.CONTROL_CONNECTING) {
            sender.sendMessage("Игровой транспорт Playit: START_BLOCKED_ENROLLMENT_BUSY");
            return;
        }
        if (enrollment.cancel() != EnrollmentControl.State.CANCEL_REQUESTED) {
            sender.sendMessage("Игровой транспорт Playit: HANDOFF_FAILED");
            return;
        }
        final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        handoff = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!gameStartAllowed() || System.nanoTime() >= deadline) {
                cancelHandoff();
                sender.sendMessage("Игровой транспорт Playit: HANDOFF_BLOCKED_OR_TIMED_OUT");
            } else if (enrollment.canStartTransport()) {
                cancelHandoff();
                startGameNow(sender);
            }
        }, 1L, 20L);
        sender.sendMessage("Игровой транспорт Playit: HANDOFF_PENDING");
    }

    private boolean gameStartAllowed() {
        return isEnabled() && control != null && enrollment != null && session != null
            && getConfig().getBoolean("enabled", false)
            && getConfig().getBoolean("allow-experimental-loopback-test", false)
            && TestPolicy.eligible(getServer());
    }

    private void startGameNow(CommandSender sender) {
        if (!gameStartAllowed()) {
            sender.sendMessage("Игровой транспорт Playit: START_BLOCKED");
            return;
        }
        StatusProbe.State state = control.start(true, true, true, true);
        if (state == StatusProbe.State.START_REQUESTED ||
                (state == StatusProbe.State.START_BLOCKED && control.hasOwnedProvider())) {
            session.attach();
        }
        sender.sendMessage("Игровой транспорт Playit: " + state.name());
    }

    private void cancelHandoff() {
        BukkitTask pending = handoff;
        handoff = null;
        if (pending != null) pending.cancel();
    }

    private boolean isActualLocalConsole(CommandSender sender) {
        return CommandPolicy.mayManage(sender) && sender == getServer().getConsoleSender();
    }
}
