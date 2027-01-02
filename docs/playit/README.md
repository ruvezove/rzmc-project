# RZMC Playit

Java transport integration for the dedicated `v26.3-playit_gg` branch of RZMC v1.40.

- Vendored source: playit-cloud/playit-companion, commit 806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e (v0.1.2), MIT license (Copyright 2025 Skye), https://github.com/playit-cloud/playit-companion/tree/806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e . The license accompanies the server resources; the RZMC adapter is separate.
- Java 25 transport uses the existing RZMC Netty, Gson and SLF4J dependencies. The dedicated management plugin is enabled on installation. The owner starts enrollment, completes setup in Playit and explicitly starts Minecraft TCP forwarding; autostart defaults off.
- The integration keeps standard Minecraft authentication and transport checks. Offline-mode requires the supported verified admission integration. It does not create arbitrary routes or alter remote player identity.
- Validation: Java compilation, local TCP forwarding, control registration and isolated adapter tests have passed. Authenticated external Minecraft gameplay, IP-policy compatibility and production performance have not yet been verified.

See [the adapter guide](../../playit-plugin/README.md) for commands and lifecycle details.
