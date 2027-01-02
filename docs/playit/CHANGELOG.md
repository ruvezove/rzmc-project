# Playit integration changelog

## playit-alpha.1 (base RZMC v1.40)

- Imported the pinned MIT-licensed Java transport source for experimental compatibility evaluation. No active provider, remote registration, or network startup.

## playit-alpha.2 (base RZMC v1.40)

- Added opt-in Minecraft Java TCP-only transport mode, without custom routes or automatic remote tunnel creation. Enabled TCP_NODELAY and SO_KEEPALIVE on both TCP connections. Source compilation with Java 25 passed.
