# RZMC Playit adapter

Version 0.16-SNAPSHOT; Bukkit API 26.3; Java 25. This plugin controls the Java transport embedded in the matching RZMC Playit kernel. The MIT-licensed companion source is pinned to `806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e`. The adapter does not bundle core or vendor classes.

## Configuration and ownership

- Installing the dedicated adapter enables its commands. The legacy enable flags are no longer required. No transport or enrollment starts on plugin enable; autostart defaults off.
- Only the local server console can request enrollment, transport start and stop, or credential removal. Status permissions remain separate from management permissions.
- The existing transport and game admission policy remains in force. Minecraft Java TCP uses the fixed local listener. Offline-mode requires the supported verified admission integration; the warning does not substitute for authentication. No arbitrary routes or player identity changes are made.
- One owned control session or game transport is active at a time. The owner should complete Playit setup before requesting the game transport. Do not hot-reload the plugin while either session is active.

## Commands

| Command | Meaning |
|---|---|
| `/playit claim` | Request official agent enrollment or resume a provisioned control session. |
| `/playit claim status` | Report enrollment/control state. |
| `/playit claim cancel` | Request controller stop. |
| `/playit start` | Request game transport, including orderly controller handoff when necessary. |
| `/playit status` | Report the core observation attachment. |
| `/playit transport-status` | Report the transport lifecycle; registration and local forwarding do not prove authenticated gameplay. |
| `/playit attach` / `detach` | Manage status observation. |
| `/playit stop agent` / `stop controller` | Request stop of the corresponding owned session. |
| `/playit autostart [toggle\|on\|off\|status]` | Configure automatic startup after server load. |
| `/playit rmkey` | Stop owned sessions before removing the local credential; does not delete remote tunnels. |

Registration links are presented only through the authorized local provisioning flow. The adapter never accepts or logs credentials. Remote allocations and tunnel setup are managed through Playit.

## Build

Supply local matching RZMC API/core JARs and already available dependencies:

```
gradle -PrzmcApiJar=<local-api-jar> -PrzmcCoreJar=<local-core-jar> -PrzmcApiDeps=<local-dependency-classpath> -PrzmcBuildDir=<isolated-output-dir> jar statusRegression
```

The adapter JAR contains only its own classes and resources. Core and vendor classes must come from the matching kernel.

## Validation

Java 25 source compilation and 117 isolated lifecycle, policy and status assertions passed. Previous stages also verified local TCP forwarding and the Playit control registration acknowledgement. The current branch has not completed authenticated external-gameplay acceptance or production performance testing. A public tunnel must not be used as a substitute for game authentication.
