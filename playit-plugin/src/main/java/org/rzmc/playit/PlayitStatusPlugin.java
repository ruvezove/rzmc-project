package org.rzmc.playit;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import java.util.concurrent.TimeUnit;
import org.rzmc.playit.internal.ExperimentalPlayitTunnelService;
import org.rzmc.playit.internal.ExperimentalPlayitEnrollment;

public final class PlayitStatusPlugin extends JavaPlugin implements Listener {
    private static final String USAGE =
        "Usage: /playit <status|transport-status|attach|detach|stop|claim|claim status|claim cancel|"
        + "start reviewed-loopback-policy>";

    private StatusProbe session;
    private OwnedProviderControl<ExperimentalPlayitTunnelService> control;
    private EnrollmentControl<ExperimentalPlayitEnrollment> enrollment;
    private BukkitTask handoff;

    @Override
    public void onEnable() {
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
        cancelHandoff();
        if (session != null) {
            session.disable();
            session = null;
        }
        if (control != null) {
            // Core stop is asynchronous: release only the provider we own.
            if (!control.close()) {
                getLogger().warning("Playit provider cleanup request failed.");
            }
            control = null;
        }
        if (enrollment != null) {
            if (!enrollment.close()) {
                getLogger().warning("Playit enrollment cleanup request failed.");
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
            sender.sendMessage("You do not have permission to use the Playit status adapter.");
            return true;
        }
        if (args.length == 0 || session == null || control == null || enrollment == null) {
            sender.sendMessage(USAGE);
            return true;
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("claim") && args[1].equalsIgnoreCase("status")) {
            sender.sendMessage("Playit enrollment: " + enrollment.status().name());
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("claim") && args[1].equalsIgnoreCase("cancel")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Only the local server console may cancel enrollment.");
                return true;
            }
            sender.sendMessage("Playit enrollment: " + enrollment.cancel().name());
            return true;
        }
        if (args[0].equalsIgnoreCase("start") || args[0].equalsIgnoreCase("claim")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Only the local server console may request an experimental action.");
                return true;
            }
            boolean claim = args[0].equalsIgnoreCase("claim");
            boolean reviewed = args.length == 2 && args[1].equals("reviewed-loopback-policy");
            if ((!claim && !reviewed) || (claim && args.length != 1 && !reviewed)) {
                sender.sendMessage(claim ? USAGE : "Action blocked: explicit reviewed-loopback-policy acknowledgement required.");
                return true;
            }

            boolean enabled = getConfig().getBoolean("enabled", false);
            boolean testOptIn = getConfig().getBoolean("allow-experimental-loopback-test", false);
            if (args[0].equalsIgnoreCase("claim")) {
                if (handoff != null) {
                    sender.sendMessage("Playit handoff is in progress.");
                    return true;
                }
                EnrollmentControl.State state = enrollment.claim((ConsoleCommandSender) sender,
                    enabled, testOptIn, true, TestPolicy.enrollmentEligible(getServer()), control.canBeginEnrollment());
                sender.sendMessage("Playit enrollment: " + state.name());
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
            sender.sendMessage("Playit enrollment: " + enrollment.status().name());
            return true;
        }
        if (args[0].equalsIgnoreCase("cancel-claim")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Only the local server console may cancel enrollment.");
                return true;
            }
            sender.sendMessage("Playit enrollment: " + enrollment.cancel().name());
            return true;
        }

        StatusProbe.State state;
        if (args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("Playit core link: " + session.attachmentStatus().name());
            return true;
        } else if (args[0].equalsIgnoreCase("transport-status")) {
            if (handoff != null) {
                sender.sendMessage("Playit adapter: HANDOFF_PENDING");
                return true;
            }
            state = session.status();
        } else if (args[0].equalsIgnoreCase("attach")) {
            state = session.attach();
        } else if (args[0].equalsIgnoreCase("detach")) {
            state = session.detach();
        } else if (args[0].equalsIgnoreCase("stop")) {
            if (!isActualLocalConsole(sender)) {
                sender.sendMessage("Only the local server console may request a provider stop.");
                return true;
            }
            cancelHandoff();
            state = control.stop();
        } else {
            sender.sendMessage(USAGE);
            return true;
        }
        sender.sendMessage("Playit adapter (provider-reported only): " + state.name());
        return true;
    }

    /** Control session is stopped first; actual game policy is rechecked before starting. */
    private void requestGameStart(CommandSender sender) {
        if (!gameStartAllowed()) {
            sender.sendMessage("Playit adapter: START_BLOCKED");
            return;
        }
        if (handoff != null) {
            sender.sendMessage("Playit adapter: HANDOFF_PENDING");
            return;
        }
        if (enrollment.canStartTransport()) {
            startGameNow(sender);
            return;
        }
        EnrollmentControl.State state = enrollment.status();
        if (state != EnrollmentControl.State.CONTROL_REGISTERED && state != EnrollmentControl.State.CONTROL_CONNECTING) {
            sender.sendMessage("Playit adapter: START_BLOCKED_ENROLLMENT_BUSY");
            return;
        }
        if (enrollment.cancel() != EnrollmentControl.State.CANCEL_REQUESTED) {
            sender.sendMessage("Playit adapter: HANDOFF_FAILED");
            return;
        }
        final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
        handoff = getServer().getScheduler().runTaskTimer(this, () -> {
            if (!gameStartAllowed() || System.nanoTime() >= deadline) {
                cancelHandoff();
                sender.sendMessage("Playit adapter: HANDOFF_BLOCKED_OR_TIMED_OUT");
            } else if (enrollment.canStartTransport()) {
                cancelHandoff();
                startGameNow(sender);
            }
        }, 1L, 20L);
        sender.sendMessage("Playit adapter: HANDOFF_PENDING");
    }

    private boolean gameStartAllowed() {
        return isEnabled() && control != null && enrollment != null && session != null
            && getConfig().getBoolean("enabled", false)
            && getConfig().getBoolean("allow-experimental-loopback-test", false)
            && TestPolicy.eligible(getServer());
    }

    private void startGameNow(CommandSender sender) {
        if (!gameStartAllowed()) {
            sender.sendMessage("Playit adapter: START_BLOCKED");
            return;
        }
        StatusProbe.State state = control.start(true, true, true, true);
        if (state == StatusProbe.State.START_REQUESTED ||
                (state == StatusProbe.State.START_BLOCKED && control.hasOwnedProvider())) {
            session.attach();
        }
        sender.sendMessage("Playit adapter (provider-reported only): " + state.name());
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
