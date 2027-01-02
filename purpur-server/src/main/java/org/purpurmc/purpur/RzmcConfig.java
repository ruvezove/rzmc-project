package org.purpurmc.purpur;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class RzmcConfig {
    private static final String CONTEXTUAL_XRAY = "settings.security.contextual-anti-xray";
    private static final String BAD_PACKETS = "settings.security.native-bad-packets";
    private static final String FAST_USE = "settings.security.native-fast-use";
    private static final String GHOST_ITEM = "settings.security.native-ghost-item";
    private static final String INSTANT_DELAY = "settings.security.instant-use-delay-ticks";
    private static final String COOLDOWNS = "settings.security.projectile-cooldowns";
    private static final List<String> LEGACY_PATHS = List.of(BAD_PACKETS, FAST_USE, INSTANT_DELAY, COOLDOWNS, GHOST_ITEM, CONTEXTUAL_XRAY);

    public static volatile boolean rzmcContextualAntiXray = true;
    public static volatile boolean rzmcNativeBadPackets = true;
    public static boolean rzmcNativeFastUse = true;
    public static boolean rzmcNativeGhostItem = true;
    public static boolean rzmcNativeFastBreak = true;
    public static int rzmcBlockBreakDelayTicks = 1;
    public static boolean rzmcNativeFastPlace = true;
    public static int rzmcBlockPlacementDelayTicks = 4;
    public static int rzmcCreativePlacementDelayTicks = 1;
    public static int rzmcInstantUseDelayTicks = 4;
    public static Map<String, Integer> rzmcProjectileCooldownOverrides = Map.of();

    public static volatile boolean rzmcRemoveFloatingTerrain = false;
    public static volatile boolean rzmcWorldGenEnabled = true;
    public static volatile boolean rzmcChunkLoadingEnabled = true;
    public static boolean rzmcProtectDimensionHeight = false;
    public static boolean rzmcProtectUnopenedLoot = false;
    public static int rzmcWorldGenMaxChunks = 16384;

    private static Path configPath;

    private RzmcConfig() {}

    public static synchronized void setWorldGenSwitch(boolean generation, boolean enabled) throws IOException {
        Path path = configPath;
        if (path == null || !Files.isRegularFile(path) || Files.isSymbolicLink(path)) {
            throw new IOException("RZMC configuration is unavailable");
        }
        YamlConfiguration next = new YamlConfiguration();
        try {
            next.load(path.toFile());
        } catch (InvalidConfigurationException ex) {
            throw new IOException("Cannot read RZMC configuration", ex);
        }
        next.set(generation ? "settings.worldgen.enabled" : "settings.worldgen.loading-enabled", enabled);
        Path temporary = Files.createTempFile(path.getParent(), ".rzmc-worldgen-", ".tmp");
        try {
            next.save(temporary.toFile());
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        if (generation) rzmcWorldGenEnabled = enabled;
        else rzmcChunkLoadingEnabled = enabled;
    }

    public static synchronized void init(File file, YamlConfiguration legacy) {
        YamlConfiguration next = new YamlConfiguration();
        try {
            if (file.exists()) next.load(file);
            // Existing RZMC settings take precedence. Migrate only the formerly owned keys.
            for (String path : LEGACY_PATHS) {
                if (!next.contains(path, true) && legacy.contains(path, true)) {
                    Object value = legacy.get(path);
                    if (value instanceof ConfigurationSection section) next.createSection(path, section.getValues(false));
                    else next.set(path, value);
                }
            }
            next.options().header("RZMC configuration").copyDefaults(true);
            next.addDefault("settings.gameplay.protect-unopened-loot-containers", false);
            RzmcWorldRules.addDefaults(next);
            next.addDefault("settings.worldgen.enabled", true);
            next.addDefault("settings.worldgen.loading-enabled", true);
            // Startup-only profile. Main reads the immutable claim before world registry loading.
            next.addDefault("settings.world-height.world", "");
            next.addDefault("settings.world-height.min-y", -64);
            next.addDefault("settings.world-height.height", 448);
            next.addDefault("settings.world-height.logical-height", 384);
            next.addDefault("settings.world-height.nether.enabled", false);
            next.addDefault("settings.world-height.nether.min-y", 0);
            next.addDefault("settings.world-height.nether.height", 256);
            next.addDefault("settings.world-height.nether.logical-height", 128);
            next.addDefault("settings.world-height.end.enabled", false);
            next.addDefault("settings.world-height.end.min-y", 0);
            next.addDefault("settings.world-height.end.height", 256);
            next.addDefault("settings.world-height.end.logical-height", 256);
            next.addDefault("settings.world-height.protect-existing-profiles", false);
            next.addDefault("settings.world-height.migration-preflight.enabled", false);
            next.addDefault("settings.world-height.migration-preflight.apply-expansion", false);
            next.addDefault("settings.world-height.migration-preflight.source-logical-height", 384);
            next.addDefault("settings.world-height.migration-preflight.target-logical-height", 448);
            next.addDefault("settings.world-height.migration-preflight.original-world", "");
            next.addDefault("settings.world-height.migration-preflight.staging-world", "");
            next.addDefault("settings.world-height.migration-preflight.dimension", "minecraft:overworld");
            next.addDefault("settings.world-height.migration-preflight.source-min-y", -64);
            next.addDefault("settings.world-height.migration-preflight.source-height", 384);
            next.addDefault("settings.world-height.migration-preflight.target-min-y", -64);
            next.addDefault("settings.world-height.migration-preflight.target-height", 448);
            next.addDefault("settings.worldgen.remove-floating-terrain-blocks", false);
            next.addDefault("settings.worldgen.max-candidate-chunks", 16384);
            next.addDefault(CONTEXTUAL_XRAY, true);
            next.addDefault(BAD_PACKETS, true);
            next.addDefault(FAST_USE, true);
            next.addDefault(GHOST_ITEM, true);
            next.addDefault("settings.security.native-fast-break", true);
            next.addDefault("settings.security.block-break-delay-ticks", 1);
            next.addDefault("settings.security.native-fast-place", true);
            next.addDefault("settings.security.block-placement-delay-ticks", 4);
            next.addDefault("settings.security.creative-block-placement-delay-ticks", 1);
            next.addDefault(INSTANT_DELAY, 4);
            if (!next.contains(COOLDOWNS, true)) next.createSection(COOLDOWNS);
            Map<String, Integer> overrides = new HashMap<>();
            ConfigurationSection section = next.getConfigurationSection(COOLDOWNS);
            if (section != null) {
                section.getValues(false).forEach((key, value) -> {
                    if (value instanceof Integer ticks && ticks >= 0 && ticks <= 1200) overrides.put(key, ticks);
                });
            }
            RzmcWorldRules.load(next);
            next.save(file);
            // Do not remove the legacy copies before the new configuration is safely saved.
            for (String path : LEGACY_PATHS) {
                if (legacy.contains(path, true)) legacy.set(path, null);
            }
            rzmcNativeFastUse = next.getBoolean(FAST_USE, true);
            rzmcNativeGhostItem = next.getBoolean(GHOST_ITEM, true);
            rzmcNativeFastBreak = next.getBoolean("settings.security.native-fast-break", true);
            rzmcBlockBreakDelayTicks = Math.clamp(next.getInt("settings.security.block-break-delay-ticks", 1), 1, 1200);
            rzmcNativeFastPlace = next.getBoolean("settings.security.native-fast-place", true);
            rzmcBlockPlacementDelayTicks = Math.clamp(next.getInt("settings.security.block-placement-delay-ticks", 4), 1, 1200);
            rzmcCreativePlacementDelayTicks = Math.clamp(next.getInt("settings.security.creative-block-placement-delay-ticks", 1), 1, 1200);
            rzmcInstantUseDelayTicks = Math.clamp(next.getInt(INSTANT_DELAY, 4), 1, 1200);
            rzmcProjectileCooldownOverrides = Map.copyOf(overrides);
            rzmcContextualAntiXray = next.getBoolean(CONTEXTUAL_XRAY, true);
            rzmcNativeBadPackets = next.getBoolean(BAD_PACKETS, true);
            rzmcRemoveFloatingTerrain = next.getBoolean("settings.worldgen.remove-floating-terrain-blocks", false);
            rzmcWorldGenEnabled = next.getBoolean("settings.worldgen.enabled", true);
            rzmcChunkLoadingEnabled = next.getBoolean("settings.worldgen.loading-enabled", true);
            rzmcProtectDimensionHeight = next.getBoolean("settings.world-height.protect-existing-profiles", false);
            rzmcProtectUnopenedLoot = next.getBoolean("settings.gameplay.protect-unopened-loot-containers", false);
            rzmcWorldGenMaxChunks = Math.clamp(next.getInt("settings.worldgen.max-candidate-chunks", 16384), 1, 65536);
            configPath = file.toPath().toAbsolutePath().normalize();
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException("Could not load or save RZMC configuration: " + file, ex);
        }
    }
}
