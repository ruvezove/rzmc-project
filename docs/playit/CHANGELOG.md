# Playit integration changelog

## RZMC v1.40 playit v0.01

- Imported the pinned MIT-licensed Java transport source for compatibility evaluation. No active provider, remote registration, or network startup.

## RZMC v1.40 playit v0.02

- Added opt-in Minecraft Java TCP-only transport mode, without custom routes or automatic remote tunnel creation. Enabled TCP_NODELAY and SO_KEEPALIVE on both TCP connections. Source compilation with Java 25 passed.

## RZMC v1.40 playit v0.03

- Added optional core service for explicit, owner-controlled lifecycle of the Minecraft TCP-only transport on an isolated online-mode, whitelisted loopback test server. Status remains unverified pending end-to-end gameplay. No automatic startup or account enrollment. Java 25 compile and 29 isolated policy checks passed.

## RZMC v1.40 playit v0.04

- Coordinate both TCP endpoints before application data forwarding; release unforwarded buffers and close both halves on an ordinary terminal failure. 17 isolated Netty checks passed.

## RZMC v1.40 playit v0.05

- Added explicit local-console enrollment using the existing upstream claim API, owner-only local credential persistence, exclusive lifecycle and safe shutdown. Registration requires manual approval; no automatic remote tunnel creation or startup. 36 isolated policy/lifecycle checks and synthetic private key-store checks passed.

## RZMC v1.40 playit v0.06

- Added original separate RZMC Playit management plugin, with explicit console commands for enrollment/start/stop and truthful status, using canonical core classes as compile-only dependencies. 90 isolated plugin tests passed; offline standalone JAR build passed.

## RZMC v1.40 playit v0.07

- Separate local-console agent enrollment from Minecraft game authentication. Public game transport retains its independent admission policy. Source compilation passed; 6 core separation checks and 96 plugin model assertions passed offline.

## RZMC v1.40 playit v0.08

- Simplified Playit command interface; /playit is primary (old alias retained). Enrollment and attachment status are distinct from actual tunnel status; local-console operation and independent admission checks preserved. 99 plugin model assertions passed.

## RZMC v1.40 playit v0.09

- Enrollment displays the approval link only after successful initial setup, uses a shorter truthful companion/fork version label, bounds each enrollment API request and reports fixed non-sensitive failure categories. No game-transport admission policy changes. 8/8 offline API response fixtures and 99 plugin assertions passed.

## RZMC v1.40 playit v0.10

- Enrollment detects an existing private agent key via metadata only and reports KEY_PRESENT after restart; repeated claim no longer initiates re-enrollment or overwrites credentials. Claim API timeout increased to 180 seconds. The game transport admission policy is unchanged. 6/6 synthetic storage checks and 103 plugin assertions passed.

## RZMC v1.40 playit v0.11

- After successful owner enrollment, keep the authenticated agent control session alive. An explicit claim with an existing key resumes that control session without replacing the key. Report CONTROL_CONNECTING / CONTROL_REGISTERED based on the remote acknowledgement. Control-only mode never initiates data channels or creates remote tunnels; gameplay transport remains separate. Java 25 and 107 plugin assertions passed offline.

## RZMC v1.40 playit v0.12

- Added explicit orderly handoff from the registered control session to the standard Minecraft TCP transport, with independent game admission policy revalidation. Control registration and successful local forwarding are reported separately. Actual loopback request/response forwarding and local-connect callback passed, plus 107 plugin model assertions. No external game traffic tested.

## RZMC v1.40 playit v0.13

- Added owner-controlled persisted autostart (default off), separate stop agent/controller, Russian console messages and context-sensitive tab completion. Startup does not bypass the existing game admission policy. 113 plugin model assertions and local TCP forwarding test passed.

**BugFix v0.13:** Reissuing autostart on starts a stopped agent without duplicating a live or uncertain session.

## RZMC v1.40 playit v0.14

- Added local-console /playit unlink to stop active sessions and remove the local agent credential without deleting remote tunnels. Source-only change; build and runtime verification pending.

## RZMC v1.40 playit v0.15

- Added optional offline-mode admission with the pinned AuthMe Reloaded release, mandatory password authentication and live configuration checks. Public forwarding remains unavailable until the local test account is provisioned and required security settings are active. Standard online-mode is unchanged. Paperclip and plugin builds passed; 117 isolated regression assertions passed. Authenticated external gameplay has not yet been verified.

**BugFix v0.15:** Always display the operator responsibility warning on plugin enable and every game transport start request. Existing admission and transport policies are unchanged. Java 25 source compilation and 117 offline regression assertions passed.

## RZMC v1.40 playit v0.16

- Run the game transport directly with a saved key. Enrollment closes after confirmation. The local console can confirm unlinking within 30 seconds.
- Start asynchronously on plugin enable when configured. Recover from lost control replies and report active TCP connections separately from registration.
- Remove whitelist, AuthMe and online-mode requirements for the transport. Server operators remain responsible for player authentication.
