# Playit Java transport experiment
- Base: RZMC v1.40, branch v26.3-playit_gg.
- Vendored source: playit-cloud/playit-companion, commit 806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e (v0.1.2), MIT license (Copyright 2025 Skye), https://github.com/playit-cloud/playit-companion/tree/806f8b0ddeb05b20cf0904c45ef2efff1fb82a5e .
- The unmodified upstream core source and config template are preserved, with license included in server resources. This is not an active tunnel. The upstream Bukkit plugin is not included.
- Java 25 source compatibility checked independently against existing RZMC Netty 4.2.16.Final, Gson 2.14.0, SLF4J 2.0.17. No live Playit session has been verified. The companion is unmaintained.
- Activation must remain disabled pending a validated dedicated Minecraft-only route, standard login and server-side protections, credential ownership, complete lifecycle/health checks, and normal gameplay acceptance. No change to existing network listeners or identity handling.
- Do not use this branch as a production tunnel until a safe operator-controlled adapter is completed and tested.

An experimental operator-controlled provider and independent adapter are present as of playit v0.06. They default off and require the actual online-mode, whitelist-enforced localhost test server. The operator explicitly starts enrollment in the visible console, approves the official Playit page, creates a Minecraft Java tunnel in the dashboard and starts the transport. End-to-end connectivity and strict IP-policy compatibility remain unverified. See playit-plugin/README.md. No production use.
