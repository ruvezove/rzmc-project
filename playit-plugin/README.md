# RZMC Playit adapter

Version 0.16-SNAPSHOT; Bukkit API 26.3; Java 25. This plugin controls the Java transport embedded in the matching RZMC Playit kernel. The MIT-licensed companion source is pinned to `806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e`. The adapter does not bundle core or vendor classes.

## Quick start

Install the matching adapter, bind the server to 127.0.0.1 and configure a Minecraft Java TCP tunnel in Playit. Use the physical server console for management.

1. Run `playit claim` once and confirm in the browser. Enrollment closes after saving the key.
2. Run `playit start` directly on subsequent launches. Use `playit autostart on` for asynchronous startup during plugin enable. The default is off.
3. Run `playit status` for connection details or `playit stop` to stop retries.
4. To change accounts, run `playit unlink` followed by `playit unlink confirm` within 30 seconds. This disables autostart and removes the local key after shutdown. Remote tunnels remain intact.

The transport does not enforce player authentication. Protect public access separately. See the [command reference](PHASE3-UX-RU.md).

## Build

Supply local matching RZMC API/core JARs and already available dependencies:

```
gradle -PrzmcApiJar=<local-api-jar> -PrzmcCoreJar=<local-core-jar> -PrzmcApiDeps=<local-dependency-classpath> -PrzmcBuildDir=<isolated-output-dir> jar statusRegression transportRegression
```

The adapter JAR contains only its own classes and resources. Core and vendor classes must come from the matching kernel.
