# RZMC Playit adapter (Phase 3, experimental)

Version 0.13-SNAPSHOT; Bukkit API 26.3; Java 25. This is an original plugin adapter to the RZMC **experimental** core service. It is not a standalone Playit agent and is not proven ready for production. The pinned identified MIT-licensed companion is `806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e`; the actual companion/core implementation and license are managed by the matching child kernel, not bundled in this plugin.

## Configuration and ownership

- Both `enabled: false` and `allow-experimental-loopback-test: false` are default. No factory, provider registration, claim, credential access, networking or start action occurs at plugin enable. Changes require the owner's normal isolated test-server startup, not reload while a worker is active.
- The plugin compiles against the canonical core classes `org.rzmc.playit.api.PlayitTunnelService`, `org.rzmc.playit.internal.ExperimentalPlayitTunnelService` and `org.rzmc.playit.internal.ExperimentalPlayitEnrollment`. They are compileOnly and must be present in the matching child kernel. Do not install this plugin into a kernel missing these classes.
- The game-transport policy requires actual online-mode, whitelist enabled and enforced, a specific loopback listener, a valid existing server port, and a non-stopping server. Local-console enrollment alone is independent of game authentication; it cannot start or accept game connections. The adapter and core both independently check the actual policy. An explicit owner-reviewed acknowledgement is needed per management action; it is an assertion of owner review, not proof of compatibility.
- Java Minecraft only, fixed server listener, no arbitrary custom routes. Playit itself handles accounts, allocation and quotas. No fake registration, identity or connection state is inferred.
- Only the actual local server console may request start/stop/claim/cancel. Remote console and in-game operators cannot invoke them. Operators with `rzmc.playit.status` can read status and attach/detach the observer.
- One owned transport and one owned enrollment lifecycle per plugin instance; claims and transport starts exclude each other while the other is active or status is uncertain. Do not use reload/hot swapping during either lifecycle. Plugin disable requests asynchronous cleanup only of the objects it owns.

## Owner-controlled commands (isolated test only)

| Command | Meaning |
|---|---|
| `/playit claim` | Explicit local-console request for official enrollment. Core requires an actual interactive OS console; otherwise blocks. The core's enrollment uses its private provisioning mechanism; no claim URL or credential is passed through chat/logger/status. CLAIM_REQUESTED is queued, not accepted. |
| `/playit claim status` | Fixed enrollment state only. ACCEPTED is provider-reported owner-approved enrollment, not a connected Minecraft tunnel. |
| `/playit claim cancel` | Local console requests cancellation of the owned enrollment, not a confirmed completion. |
| `/playit start reviewed-loopback-policy` | Explicit local-console request to start the already-provisioned matching experimental core transport. Core independently validates the test policy; START_REQUESTED means queued only. |
| `/playit status` | Core attachment only: DETACHED or ATTACHED. Use /playit transport-status for provider state; UNVERIFIED is not RUNNING. |
| `/playit attach` / `detach` | Local observation binding to existing exact registration owned by this plugin. No external action. |
| `/playit stop` | Local console requests async stop of this plugin's exact owned transport even while STARTING/UNVERIFIED. STOP_REQUESTED is not completion. |

Owner provides/approves provisioning directly using the official service. The core uses its private local agent-key storage (relative path `playit/agent_key.txt` at the server world-container root); the adapter never accepts, reads, copies, prints or logs credentials. After successful manual enrollment, the owner creates the appropriate Minecraft Java tunnel directly in the official Playit dashboard before explicitly requesting transport start. No claim is automatic. The plugin never creates/chooses a public address, manages arbitrary routes, or validates external connectivity. If there is no interactive OS console and no already provisioned identity, enrollment is blocked; do not paste identity material into Minecraft commands.

## Build

Supply a local RZMC API JAR and matching child core JAR (or development core classes directory), plus its already available local dependencies. No remote dependency downloads are configured:

```
gradle -PrzmcApiJar=<local-api-jar> -PrzmcCoreJar=<local-core-jar> -PrzmcApiDeps=<local-dependency-classpath> -PrzmcBuildDir=<isolated-output-dir> jar statusRegression
```

Dependency path separator follows the host platform. The Java JAR contains only original adapter classes and resources. It must not contain any canonical core API/implementation, vendor classes, or tests.

## Evidence and stop condition

Actual standalone Gradle 9.8.0 offline Java 25 compilation and JAR against the local RZMC 26.3 API plus compiled Phase 3 core candidate passed. Isolated simulated lifecycle, policy, local-console, mutual exclusion and status checks: 90/90 PASS. The test stop/claim/start paths modify fake counters and state only.

No actual enrollment, credential reading, external API call, transport, public exposure, live server launch or in-game client test was performed. No assertion of reachability, owner identity consistency, protection compatibility, performance, or verified readiness. Integration remains experimental and unverified on real client/server traffic; no installation in a live server.

An existing private credential is reported as KEY_PRESENT after restart using file metadata only; this is not remote verification. Repeated claim explicitly resumes the existing key for the control-only connection without replacing it. Claim requests have a 180-second per-request timeout.

After owner approval, the agent maintains its authenticated control connection. CONTROL_REGISTERED denotes a received registration acknowledgement, not proof of a working Minecraft tunnel. Data channels and automatic remote tunnel creation are disabled in this mode; stopping the enrollment/control session is explicit via playit claim cancel or normal server stop.

Autostart: playit autostart [toggle|on|off|status], default off. playit start requests the game transport and orderly controller handoff subject to actual admission policy. playit stop agent stops only the game transport (and pending handoff); playit stop controller stops only the enrollment/control session. transport-status reports TUNNEL_REGISTERED/FORWARDING as evidence of control ack/local TCP establishment, not proof of authenticated game login. Russian messages preserve technical status identifiers.

`playit rmkey` requests both owned sessions to stop, waits for verified cleanup and removes only the private local credential. It does not delete the agent or tunnels in the Playit dashboard. Re-enrollment is explicit via `playit claim`. A failed or unverified stop leaves the credential untouched.

Offline-mode transport additionally supports the pinned AuthMe 6.1.0-b2795 Paper plugin with mandatory pre-join authentication, disabled public registration/session caching, restricted pre-auth actions, and at least one pre-provisioned whitelisted account. No operator accounts are permitted in this mode. The core checks the actual running provider and its effective settings before starting and accepting connections. Local authentication and external tunnel acceptance still need real gameplay verification.
