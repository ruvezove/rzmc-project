package org.rzmc.playit;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import java.util.List;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.util.concurrent.TimeUnit;
import org.rzmc.playit.internal.ExperimentalPlayitTunnelService;
import org.rzmc.playit.internal.ExperimentalPlayitEnrollment;

public final class PlayitStatusPlugin extends JavaPlugin implements Listener {
    private static final String TUNNEL_WARNING = "Внимание: вы используете публичный туннель Playit на свой страх и риск. За авторизацию и защиту игрового сервера отвечает его владелец.";
    private static final String USAGE = """
        Playit — команды локальной консоли
        /playit claim — один раз привязать агент по ссылке в браузере.
        /playit start — запустить игровой агент с сохранённым ключом.
        /playit stop — остановить игровой агент.
        /playit autostart on|off|toggle — включить, выключить или переключить запуск вместе с сервером.
        /playit status — проверить привязку, автозапуск, туннель и подключения.
        /playit claim cancel — отменить ожидание подтверждения.
        /playit unlink — отвязать ключ перед сменой аккаунта.
        После перезапуска достаточно /playit start. Повторная привязка не нужна.""";

    private StatusProbe session;
    private OwnedProviderControl<ExperimentalPlayitTunnelService> control;
    private EnrollmentControl<ExperimentalPlayitEnrollment> enrollment;
    private final UnlinkConfirmation unlink = new UnlinkConfirmation();
    private BukkitTask claimWatch;
    private BukkitTask startWatch;
    private boolean retryReported;
    private BukkitTask keyRemoval;

    @Override
    public void onEnable() {
        getLogger().warning(TUNNEL_WARNING);
        saveDefaultConfig();
        session = new StatusProbe(this, getServer().getServicesManager(),
            true);
        control = new OwnedProviderControl<>(this, getServer().getServicesManager(),
            () -> ExperimentalPlayitTunnelService.create(getServer()), ExperimentalPlayitTunnelService::start);
        enrollment = new EnrollmentControl<>(() -> ExperimentalPlayitEnrollment.create(getServer()),
            ExperimentalPlayitEnrollment::beginClaim, ExperimentalPlayitEnrollment::status,
            ExperimentalPlayitEnrollment::stop,
            () -> ExperimentalPlayitEnrollment.localCredentialStatus(getServer()));
        getServer().getPluginManager().registerEvents(this, this);
        if (getConfig().getBoolean("autostart", false)) {
            requestGameStart(getServer().getConsoleSender());
        }
    }

    @Override
    public void onDisable() {
        cancelKeyRemoval();
        cancelClaimWatch();
        cancelStartWatch();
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
        if (args.length == 0 || args[0].equalsIgnoreCase("help") || session == null || control == null || enrollment == null) {
            sender.sendMessage(USAGE);
            return true;
        }

        if (keyRemoval != null) {
            sender.sendMessage("Удаление ключа Playit выполняется.");
            return true;
        }
        if (args[0].equalsIgnoreCase("unlink")) {
            if (!isActualLocalConsole(sender) || System.console() == null) {
                sender.sendMessage("Удаление ключа доступно только физической консоли.");
                return true;
            }
            if (args.length == 1) {
                unlink.arm(System.nanoTime());
                sender.sendMessage("Агент остановится, автозапуск выключится, локальный ключ будет удалён. Туннели в Playit сохранятся.");
                sender.sendMessage("Для подтверждения введите /playit unlink confirm в течение 30 секунд. Отмена — /playit unlink cancel.");
            } else if (args.length == 2 && args[1].equalsIgnoreCase("cancel")) {
                unlink.cancel();
                sender.sendMessage("Удаление ключа отменено.");
            } else if (args.length == 2 && args[1].equalsIgnoreCase("confirm") && unlink.consume(System.nanoTime())) {
                getConfig().set("autostart", false);
                saveConfig();
                requestKeyRemoval((ConsoleCommandSender) sender);
            } else {
                sender.sendMessage("Сначала введите /playit unlink и подтвердите удаление в течение 30 секунд.");
            }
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
                cancelStartWatch();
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
            unlink.cancel();
            boolean reviewed = args.length == 2 && args[1].equals("reviewed-loopback-policy");
            if (args.length != 1 && !reviewed) {
                sender.sendMessage(USAGE);
                return true;
            }

            if (args[0].equalsIgnoreCase("claim")) {
                EnrollmentControl.State state = enrollment.claim((ConsoleCommandSender) sender,
                    true, true, true, TestPolicy.eligible(getServer()), control.canBeginEnrollment());
                switch (state) {
                    case CLAIM_REQUESTED -> watchClaim(sender);
                    case KEY_PRESENT -> sender.sendMessage("Ключ уже сохранён. Запуск — /playit start. Смена аккаунта — /playit unlink.");
                    case TRANSPORT_BUSY -> sender.sendMessage("Агент уже запущен или останавливается. Для смены привязки — /playit unlink.");
                    default -> sender.sendMessage("Не удалось начать привязку Playit. " + state.name());
                }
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
            sender.sendMessage("Привязка Playit — " + enrollment.status() +
                ". Автозапуск — " + (getConfig().getBoolean("autostart", false) ? "включён" : "выключен"));
            var provider = control.ownedProvider();
            sender.sendMessage(provider == null ? "Игровой агент выключен." : provider.transportDetails());
            return true;
        } else if (args[0].equalsIgnoreCase("transport-status")) {
            var provider = control.ownedProvider();
            if (provider != null) sender.sendMessage(provider.transportDetails());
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
            cancelStartWatch();
            state = control.stop();
        } else {
            sender.sendMessage(USAGE);
            return true;
        }
        sender.sendMessage("Игровой транспорт Playit: " + state.name());
        return true;
    }

    private void requestKeyRemoval(ConsoleCommandSender sender) {
        cancelStartWatch();
        cancelClaimWatch();
        control.stop();
        enrollment.cancel();
        if (finishKeyRemoval(sender)) return;
        sender.sendMessage("Ожидание остановки агента и контроллера Playit.");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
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
                sender.sendMessage("Для новой привязки введите /playit claim.");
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
        String option = args.length == 1 ? "status" : args[1].toLowerCase(java.util.Locale.ROOT);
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
        sender.sendMessage("Настройка действует при следующем запуске сервера.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!CommandPolicy.mayView(sender)) return List.of();
        return CommandSuggestions.suggest(args, isActualLocalConsole(sender));
    }

    private void watchClaim(CommandSender sender) {
        cancelClaimWatch();
        sender.sendMessage("Готовлю ссылку Playit. Подтвердите привязку в браузере и дождитесь сообщения в консоли.");
        claimWatch = getServer().getScheduler().runTaskTimer(this, () -> {
            var state = enrollment.status();
            switch (state) {
                case STARTING, WAITING_FOR_MANUAL_APPROVAL, STOPPING -> { return; }
                case ACCEPTED -> sender.sendMessage("Агент привязан. Регистрация завершена. Теперь введите /playit start.");
                case STOPPED -> sender.sendMessage("Регистрация отменена.");
                default -> sender.sendMessage("Привязка не завершена (" + state + "). Повторите /playit claim.");
            }
            cancelClaimWatch();
        }, 1L, 10L);
    }

    private void requestGameStart(CommandSender sender) {
        if (!TestPolicy.eligible(getServer())) {
            sender.sendMessage("Проверьте server-ip=127.0.0.1 и порт сервера. Во время остановки запуск недоступен.");
            return;
        }
        if (!enrollment.canStartTransport()) {
            sender.sendMessage("Дождитесь завершения привязки или отмените её командой /playit claim cancel.");
            return;
        }
        sender.sendMessage(TUNNEL_WARNING);
        var result = control.start(true, true, true, true);
        var provider = control.ownedProvider();
        if (result != StatusProbe.State.START_REQUESTED || provider == null) {
            sender.sendMessage(provider == null ? "Ошибка запуска Playit (" + result + ")." : provider.transportDetails());
            return;
        }
        session.attach();
        cancelStartWatch();
        sender.sendMessage("Запускаю игровой агент Playit.");
        retryReported = false;
        startWatch = getServer().getScheduler().runTaskTimer(this, () -> {
            switch (provider.status()) {
                case "STARTING", "CONNECTING", "STOPPING" -> { return; }
                case "TUNNEL_REGISTERED", "FORWARDING" -> sender.sendMessage("Игровой агент подключён. " + provider.transportDetails());
                case "RECONNECTING" -> {
                    if (!retryReported) sender.sendMessage("Повторяю подключение. Проверьте сеть и наличие туннеля Minecraft Java TCP в Playit.");
                    retryReported = true;
                    return;
                }
                case "BLOCKED" -> sender.sendMessage("Ключ недоступен. Для первой привязки введите /playit claim.");
                default -> sender.sendMessage("Игровой агент остановлен. " + provider.transportDetails());
            }
            cancelStartWatch();
        }, 1L, 10L);
    }

    private void cancelStartWatch() {
        if (startWatch != null) startWatch.cancel();
        startWatch = null;
    }

    private void cancelClaimWatch() {
        if (claimWatch != null) claimWatch.cancel();
        claimWatch = null;
    }

    private boolean isActualLocalConsole(CommandSender sender) {
        return CommandPolicy.mayManage(sender) && sender == getServer().getConsoleSender();
    }
}
