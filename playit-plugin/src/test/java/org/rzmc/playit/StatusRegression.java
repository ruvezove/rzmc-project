package org.rzmc.playit;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.rzmc.playit.api.PlayitTunnelService;

public final class StatusRegression {
    private static int checks;

    private static final class FakeProvider implements PlayitTunnelService {
        String state = "STOPPED";
        boolean available;
        boolean fail;
        boolean startAllowed = true;
        int starts;
        int stops;

        boolean start(boolean enabled, boolean reviewed) {
            if (!enabled || !reviewed) {
                throw new AssertionError("start with missing explicit gates");
            }
            starts++;
            state = startAllowed ? "UNVERIFIED" : "BLOCKED";
            return startAllowed;
        }

        @Override public boolean isAvailable() { return available; }

        @Override public String status() {
            if (fail) {
                throw new IllegalStateException("test-only error");
            }
            return state;
        }

        @Override public void stop() {
            stops++;
            state = "STOPPING";
        }
    }

    private static final class FakeEnrollment {
        String state = "IDLE";
        int begins;
        int stops;
        boolean fail;

        boolean begin(ConsoleCommandSender caller, boolean enabled, boolean reviewed) {
            if (caller == null || !enabled || !reviewed) {
                throw new AssertionError("claim without explicit gates");
            }
            begins++;
            state = "WAITING_FOR_MANUAL_APPROVAL";
            return true;
        }

        String status() {
            if (fail) throw new IllegalStateException("test-only error");
            return state;
        }

        void stop() {
            stops++;
            state = "STOPPING";
        }
    }

    private static final class Registry {
        final List<RegisteredServiceProvider<PlayitTunnelService>> registrations = new ArrayList<>();
        boolean ownerEnabled = true;
        boolean rejectRegistration;
        boolean loseRegistration;
        int queries;
        int registrationsMade;
        int removals;
        int factories;
        FakeProvider created;
        final Plugin owner = fakePlugin(true);
        final Plugin other = fakePlugin(false);

        Plugin fakePlugin(boolean own) {
            return (Plugin) Proxy.newProxyInstance(Registry.class.getClassLoader(),
                new Class<?>[] {Plugin.class}, (proxy, method, args) -> {
                    if (method.getName().equals("isEnabled")) return !own || ownerEnabled;
                    throw new AssertionError("unexpected plugin lookup");
                });
        }

        FakeProvider create() {
            factories++;
            created = new FakeProvider();
            return created;
        }

        RegisteredServiceProvider<PlayitTunnelService> add(Plugin providerOwner, FakeProvider service) {
            var registration = new RegisteredServiceProvider<>(PlayitTunnelService.class,
                service, ServicePriority.Normal, providerOwner);
            registrations.add(registration);
            return registration;
        }

        ServicesManager services() {
            return (ServicesManager) Proxy.newProxyInstance(Registry.class.getClassLoader(),
                new Class<?>[] {ServicesManager.class}, (proxy, method, args) -> {
                    if (args[0] != PlayitTunnelService.class) {
                        throw new AssertionError("non-canonical service lookup");
                    }
                    switch (method.getName()) {
                        case "getRegistrations":
                            queries++;
                            return List.copyOf(registrations);
                        case "register":
                            registrationsMade++;
                            if (args[2] != owner) throw new AssertionError("wrong owner");
                            if (rejectRegistration) throw new IllegalStateException("registration failed");
                            if (!loseRegistration) add(owner, (FakeProvider) args[1]);
                            return null;
                        case "unregister":
                            removals++;
                            registrations.removeIf(r -> r.getProvider() == args[1] && r.getPlugin() == owner);
                            return null;
                        default: throw new AssertionError("unexpected service call");
                    }
                });
        }
    }

    private static CommandSender sender(Class<?> type, boolean op, boolean permission) {
        return (CommandSender) Proxy.newProxyInstance(StatusRegression.class.getClassLoader(),
            new Class<?>[] {type}, (proxy, method, args) -> switch (method.getName()) {
                case "isOp" -> op;
                case "hasPermission" -> permission;
                default -> throw new AssertionError("unexpected sender check");
            });
    }

    private static Server server(boolean online, boolean whitelist, boolean enforce, String ip,
            int port, boolean stopping) {
        return (Server) Proxy.newProxyInstance(StatusRegression.class.getClassLoader(),
            new Class<?>[] {Server.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getOnlineMode" -> online;
                case "hasWhitelist" -> whitelist;
                case "isWhitelistEnforced" -> enforce;
                case "getIp" -> ip;
                case "getPort" -> port;
                case "isStopping" -> stopping;
                case "getPluginManager" -> Proxy.newProxyInstance(StatusRegression.class.getClassLoader(),
                    new Class<?>[] {org.bukkit.plugin.PluginManager.class}, (m, called, values) -> {
                        if ("getPlugin".equals(called.getName())) return null;
                        throw new AssertionError("unexpected AuthMe discovery call");
                    });
                default -> throw new AssertionError("unexpected policy call");
            });
    }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }

    public static void main(String[] args) {
        Registry registry = new Registry();
        ServicesManager services = registry.services();
        var observer = new StatusProbe(registry.owner, services, true);
        var control = new OwnedProviderControl<>(registry.owner, services, registry::create, FakeProvider::start);

        check(registry.factories == 0 && registry.queries == 0, "load has no provider side effects");
        check(observer.status() == StatusProbe.State.DETACHED, "initial detached");
        check(CommandSuggestions.suggest(new String[]{"auto",""}, true).isEmpty(), "unknown subcommand");
        check(CommandSuggestions.suggest(new String[]{"autostart","t"}, true).equals(java.util.List.of("toggle")), "toggle completion");
        check(CommandSuggestions.suggest(new String[]{"stop",""}, true).equals(java.util.List.of("agent","controller")), "separate stop completion");
        check(CommandSuggestions.suggest(new String[]{"claim","s"}, true).equals(java.util.List.of("status")), "claim status completion");
        check(!CommandSuggestions.suggest(new String[]{""}, false).contains("start"), "no management tab hint for readers");
        check(CommandSuggestions.suggest(new String[]{"autostart",""}, false).equals(java.util.List.of("status")), "read-only autostart completion");
        check(CommandSuggestions.suggest(new String[]{"rm"}, true).equals(java.util.List.of("rmkey")), "local key removal completion");
        check(CommandSuggestions.suggest(new String[]{"rm"}, false).isEmpty(), "key removal hidden for other callers");
        check(observer.attachmentStatus() == StatusProbe.State.DETACHED, "initial binding detached");
        check(control.start(false, true, true, true) == StatusProbe.State.DISABLED, "disabled");
        check(control.start(true, false, true, true) == StatusProbe.State.START_BLOCKED, "no test opt-in");
        check(control.start(true, true, false, true) == StatusProbe.State.START_BLOCKED, "no owner review");
        check(control.start(true, true, true, false) == StatusProbe.State.START_BLOCKED, "ineligible actual policy");
        check(registry.factories == 0 && registry.registrationsMade == 0, "blocked gates don't create service");
        check(control.stop() == StatusProbe.State.NO_PROVIDER, "nothing owned to stop");

        FakeProvider foreign = new FakeProvider();
        registry.add(registry.other, foreign);
        check(observer.attach() == StatusProbe.State.NO_PROVIDER, "foreign owner refused");
        registry.ownerEnabled = false;
        check(control.start(true, true, true, true) == StatusProbe.State.DISABLED, "disabled owner");
        registry.ownerEnabled = true;
        check(control.start(true, true, true, true) == StatusProbe.State.START_REQUESTED, "simulated queued attempt");
        FakeProvider provider = registry.created;
        check(registry.factories == 1 && registry.registrationsMade == 1 && provider.starts == 1, "one owned instance");
        check(observer.attach() == StatusProbe.State.ATTACHED, "owned explicit observer binding");
        check(observer.status() == StatusProbe.State.UNVERIFIED, "not running merely because queued");
        check(observer.attachmentStatus() == StatusProbe.State.ATTACHED, "binding attached independently of readiness");
        check(control.start(true, true, true, true) == StatusProbe.State.START_BLOCKED, "duplicate unverified attempt refused");
        check(provider.starts == 1, "duplicate did not invoke provider");
        provider.state = "RUNNING";
        check(observer.status() == StatusProbe.State.UNAVAILABLE, "false availability prevents RUNNING");
        provider.state = "UNVERIFIED";
        check(control.stop() == StatusProbe.State.STOP_REQUESTED, "stop queued unverified attempt");
        check(provider.stops == 1, "stop targeted only owned instance");
        check(observer.status() == StatusProbe.State.STOPPING, "async stop not completion");
        check(observer.detach() == StatusProbe.State.DETACHED, "detach doesn't touch provider");
        check(observer.attachmentStatus() == StatusProbe.State.DETACHED, "explicit core link detached");
        check(provider.stops == 1, "no detach-stop side effect");
        check(observer.attach() == StatusProbe.State.ATTACHED, "reattach");
        provider.state = "unrecognized value";
        check(observer.status() == StatusProbe.State.UNKNOWN, "do not expose provider output");
        provider.state = null;
        check(observer.status() == StatusProbe.State.UNKNOWN, "null status");
        provider.state = "BLOCKED";
        check(observer.status() == StatusProbe.State.BLOCKED, "blocked status preserved");
        provider.fail = true;
        check(observer.status() == StatusProbe.State.PROVIDER_ERROR, "generic diagnostics");
        check(observer.status() == StatusProbe.State.DETACHED, "error detaches observer");
        provider.fail = false;
        check(observer.attach() == StatusProbe.State.ATTACHED, "attach after provider error");

        var duplicate = registry.add(registry.owner, new FakeProvider());
        check(control.start(true, true, true, true) == StatusProbe.State.PROVIDER_CHANGED, "registry ambiguity blocks start");
        check(provider.starts == 1, "ambiguous start not invoked");
        check(observer.status() == StatusProbe.State.AMBIGUOUS_PROVIDER, "ambiguity detaches");
        registry.registrations.remove(duplicate);
        check(observer.attach() == StatusProbe.State.ATTACHED, "bind after ambiguity resolved");

        var ownedRegistration = registry.registrations.stream()
            .filter(r -> r.getProvider() == provider).findFirst().orElseThrow();
        registry.registrations.remove(ownedRegistration);
        control.serviceUnregistered(ownedRegistration);
        observer.serviceUnregistered(ownedRegistration);
        check(provider.stops == 2, "lost registration stops owned attempt");
        check(observer.status() == StatusProbe.State.DETACHED, "lost registration detaches");
        check(control.start(true, true, true, true) == StatusProbe.State.PROVIDER_CHANGED, "lost registration blocks restart");
        check(registry.factories == 1, "no second instance after loss");
        check(control.close(), "owned close");
        check(provider.stops == 3, "idempotent close requests stop");
        check(control.close(), "second close");
        check(provider.stops == 3 && foreign.stops == 0, "only owned instance affected");
        check(control.start(true, true, true, true) == StatusProbe.State.DISABLED, "closed lifecycle cannot restart");

        Registry rejected = new Registry();
        rejected.rejectRegistration = true;
        var rejectedControl = new OwnedProviderControl<>(rejected.owner, rejected.services(),
            rejected::create, FakeProvider::start);
        check(rejectedControl.start(true, true, true, true) == StatusProbe.State.PROVIDER_ERROR, "register failure");
        check(rejected.created.starts == 0, "register failure cannot start");

        Registry lost = new Registry();
        lost.loseRegistration = true;
        var lostControl = new OwnedProviderControl<>(lost.owner, lost.services(), lost::create, FakeProvider::start);
        check(lostControl.start(true, true, true, true) == StatusProbe.State.PROVIDER_CHANGED, "missing registration recheck");
        check(lost.created.starts == 0, "missing registration cannot start");
        check(lostControl.close(), "lost registration cleanup");

        check(!control.canBeginEnrollment(), "closed transport cannot enroll within lifecycle");
        Registry pair = new Registry();
        var pairControl = new OwnedProviderControl<>(pair.owner, pair.services(), pair::create, FakeProvider::start);
        FakeEnrollment fake = new FakeEnrollment();
        int[] enrollmentCreations = {0};
        var enrollment = new EnrollmentControl<>(() -> { enrollmentCreations[0]++; return fake; },
            FakeEnrollment::begin, FakeEnrollment::status, FakeEnrollment::stop);
        var console = (ConsoleCommandSender) sender(ConsoleCommandSender.class, true, true);
        check(enrollment.canStartTransport() && pairControl.canBeginEnrollment(), "idle lifecycle pair");
        FakeEnrollment existing = new FakeEnrollment();
        int[] existingCreations = {0};
        var existingControl = new EnrollmentControl<>(() -> { existingCreations[0]++; return existing; },
            FakeEnrollment::begin, FakeEnrollment::status, FakeEnrollment::stop, () -> "KEY_PRESENT");
        check(existingControl.status() == EnrollmentControl.State.KEY_PRESENT, "stored credential metadata on restart");
        check(existingControl.claim(console, true,true,true,true,true) == EnrollmentControl.State.CLAIM_REQUESTED, "existing key control resume queued");
        check(existingCreations[0] == 1 && existing.begins == 1, "one explicit control resume");
        existing.state = "CONTROL_CONNECTING";
        check(existingControl.status() == EnrollmentControl.State.CONTROL_CONNECTING && !existingControl.canStartTransport(), "control connection pending");
        existing.state = "CONTROL_REGISTERED";
        check(existingControl.status() == EnrollmentControl.State.CONTROL_REGISTERED && !existingControl.canStartTransport(), "registered control excludes game transport");
        check(existingControl.claim(console, true,true,true,true,true) == EnrollmentControl.State.CLAIM_BLOCKED, "duplicate control attempt refused");
        check(existing.begins == 1, "no duplicate control attempt");
        existingControl.forgetStoppedEnrollment();
        check(existingControl.status() == EnrollmentControl.State.CONTROL_REGISTERED, "cannot forget active enrollment");
        existing.state = "STOPPED";
        existingControl.forgetStoppedEnrollment();
        check(existingControl.status() == EnrollmentControl.State.KEY_PRESENT, "reset returns to local metadata");
        check(existingControl.close(), "existing-key observer cleanup");
        check(enrollment.claim(console, false, true, true, true, true) == EnrollmentControl.State.DISABLED, "disabled claim");
        check(enrollment.claim(console, true, false, true, true, true) == EnrollmentControl.State.CLAIM_BLOCKED, "claim test opt-in required");
        check(enrollment.claim(console, true, true, false, true, true) == EnrollmentControl.State.CLAIM_BLOCKED, "claim review required");
        check(enrollment.claim(console, true, true, true, false, true) == EnrollmentControl.State.CLAIM_BLOCKED, "claim policy required");
        check(enrollment.claim(console, true, true, true, true, false) == EnrollmentControl.State.TRANSPORT_BUSY, "claim cannot overlap transport");
        check(enrollmentCreations[0] == 0 && fake.begins == 0, "claim gates before factory");
        check(enrollment.claim(console, true, true, true, true, pairControl.canBeginEnrollment()) == EnrollmentControl.State.CLAIM_REQUESTED, "explicit simulated claim request");
        check(enrollment.status() == EnrollmentControl.State.WAITING_FOR_MANUAL_APPROVAL, "claim not accepted merely queued");
        check(!enrollment.canStartTransport(), "manual claim blocks transport");
        check(enrollment.claim(console, true, true, true, true, true) == EnrollmentControl.State.CLAIM_BLOCKED, "duplicate claim refused");
        check(fake.begins == 1, "duplicate did not invoke claim");
        fake.state = "unrecognized value";
        check(enrollment.status() == EnrollmentControl.State.UNKNOWN && !enrollment.canStartTransport(), "unknown claim state fails closed");
        check(enrollment.cancel() == EnrollmentControl.State.CANCEL_REQUESTED, "explicit cancel request");
        check(enrollment.status() == EnrollmentControl.State.STOPPING && !enrollment.canStartTransport(), "cancelling blocks transport");
        fake.state = "STOPPED";
        check(enrollment.canStartTransport(), "terminal cancellation permits future explicit transport");
        check(enrollment.claim(console, true, true, true, true, true) == EnrollmentControl.State.CLAIM_REQUESTED, "explicit retry");
        fake.state = "ACCEPTED";
        check(enrollment.status() == EnrollmentControl.State.ACCEPTED && enrollment.canStartTransport(), "accepted allows owner next step");
        check(pairControl.start(true, true, true, enrollment.canStartTransport()) == StatusProbe.State.START_REQUESTED, "explicit transport after terminal enrollment");
        check(!pairControl.canBeginEnrollment(), "unverified transport blocks claim");
        check(enrollment.claim(console, true, true, true, true, pairControl.canBeginEnrollment()) == EnrollmentControl.State.TRANSPORT_BUSY, "no overlapping enrollment");
        check(fake.begins == 2, "blocked overlap did not invoke enrollment");
        check(pairControl.stop() == StatusProbe.State.STOP_REQUESTED, "stop transport request");
        check(!pairControl.canBeginEnrollment(), "transport stopping blocks enrollment");
        pair.created.state = "STOPPED";
        check(pairControl.canBeginEnrollment(), "terminal transport allows future explicit enrollment");
        check(pairControl.close() && enrollment.close(), "owned lifecycle cleanup");
        check(enrollment.status() == EnrollmentControl.State.DISABLED && !enrollment.canStartTransport(), "closed claim lifecycle");

        check(TestPolicy.eligible(server(true,true,true,"127.0.0.1",25565,false)), "isolated local policy");
        check(!TestPolicy.eligible(server(false,true,true,"127.0.0.1",25565,false)), "transport requires online-mode");
        check(TestPolicy.enrollmentEligible(server(false,true,true,"127.0.0.1",25565,false)), "local enrollment independent of game authentication");
        check(!TestPolicy.enrollmentEligible(server(false,false,true,"127.0.0.1",25565,false)), "enrollment requires whitelist");
        check(!TestPolicy.enrollmentEligible(server(false,true,false,"127.0.0.1",25565,false)), "enrollment requires enforcement");
        check(!TestPolicy.enrollmentEligible(server(false,true,true,"192.0.2.1",25565,false)), "enrollment nonloopback refused");
        check(!TestPolicy.enrollmentEligible(server(false,true,true,"127.0.0.1",0,false)), "enrollment invalid port refused");
        check(!TestPolicy.enrollmentEligible(server(false,true,true,"127.0.0.1",25565,true)), "enrollment stopping refused");
        check(!TestPolicy.eligible(server(true,false,true,"127.0.0.1",25565,false)), "requires whitelist");
        check(!TestPolicy.eligible(server(true,true,false,"127.0.0.1",25565,false)), "requires enforcement");
        check(!TestPolicy.eligible(server(true,true,true,"",25565,false)), "wildcard refused");
        check(!TestPolicy.eligible(server(true,true,true,"192.0.2.1",25565,false)), "nonloopback refused");
        check(!TestPolicy.eligible(server(true,true,true,"127.0.0.1",0,false)), "invalid port refused");
        check(!TestPolicy.eligible(server(true,true,true,"127.0.0.1",65536,false)), "invalid upper port refused");
        check(!TestPolicy.eligible(server(true,true,true,"127.0.0.1",25565,true)), "stopping refused");

        check(!CommandPolicy.mayView(sender(CommandSender.class,false,true)), "permission alone denied");
        check(!CommandPolicy.mayView(sender(CommandSender.class,true,false)), "operator without permission denied");
        check(CommandPolicy.mayView(sender(CommandSender.class,true,true)), "operator status allowed");
        check(!CommandPolicy.mayManage(sender(CommandSender.class,true,true)), "non-console management denied");
        check(!CommandPolicy.mayManage(sender(RemoteConsoleCommandSender.class,true,true)), "remote console denied");
        check(CommandPolicy.mayManage(sender(ConsoleCommandSender.class,true,true)), "local console permitted");
        System.out.println("PASS " + checks + " assertions (fake registry/provider/sender/server; no server/network)");
    }
}
