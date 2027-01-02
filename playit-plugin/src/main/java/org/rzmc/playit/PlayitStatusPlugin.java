// PlayitStatusPlugin.java — патч: сняты AuthMe/online-mode-гейты

@Override
public void onEnable() {
    getLogger().warning(TUNNEL_WARNING);
    saveDefaultConfig();
    session = new StatusProbe(this, getServer().getServicesManager(), true);
    control = new OwnedProviderControl<>(this, getServer().getServicesManager(),
        () -> ExperimentalPlayitTunnelService.create(getServer()), ExperimentalPlayitTunnelService::start);
    enrollment = new EnrollmentControl<>(() -> ExperimentalPlayitEnrollment.create(getServer()),
        ExperimentalPlayitEnrollment::beginClaim, ExperimentalPlayitEnrollment::status,
        ExperimentalPlayitEnrollment::stop,
        () -> ExperimentalPlayitEnrollment.localCredentialStatus(getServer()));
    getServer().getPluginManager().registerEvents(this, this);
}

@Override
public void onDisable() {
    cancelKeyRemoval();
    cancelHandoff();
    if (session != null) { session.disable(); session = null; }
    if (control != null) {
        if (!control.close()) getLogger().warning("Не удалось запросить остановку игрового агента Playit.");
        control = null;
    }
    if (enrollment != null) {
        if (!enrollment.close()) getLogger().warning("Не удалось запросить остановку контроллера Playit.");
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
    if (session != null) session.serviceUnregistered(event.getProvider());
    if (control != null) control.serviceUnregistered(event.getProvider());
}

@EventHandler
public void onPluginDisable(PluginDisableEvent event) {
    // AuthMe-гейт снят: выключение AuthMe больше не трогает control.
    if (session != null) session.ownerDisabled(event.getPlugin());
}

// ... onCommand без изменений до requestGameStart ...

/** Control session is stopped first; gate снят — стартуем всегда, если объекты живы. */
private void requestGameStart(CommandSender sender) {
    sender.sendMessage(TUNNEL_WARNING);
    if (!canBeginGameHandoff()) {
        sender.sendMessage("Игровой транспорт Playit: START_BLOCKED");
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
        if (!canBeginGameHandoff() || System.nanoTime() >= deadline) {
            cancelHandoff();
            sender.sendMessage("Игровой транспорт Playit: HANDOFF_BLOCKED_OR_TIMED_OUT");
        } else if (enrollment.canStartTransport()) {
            cancelHandoff();
            startGameNow(sender);
        }
    }, 1L, 20L);
    sender.sendMessage("Игровой транспорт Playit: HANDOFF_PENDING");
}

private boolean canBeginGameHandoff() {
    return isEnabled() && control != null && enrollment != null && session != null;
}