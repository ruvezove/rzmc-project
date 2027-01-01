package org.purpurmc.purpur;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public final class RzmcWorldRules {
    private RzmcWorldRules() {}

    public record Rule(boolean roofBuilding, int roofY, boolean belowBedrockBuilding, int floorY, boolean voidDamage, Integer voidStartY) {
        public boolean permitsBuild(int y) {
            return (roofBuilding || y < roofY) && (belowBedrockBuilding || y >= floorY);
        }

        public boolean damagesBelow(double y, double nativeBoundary) {
            return voidDamage && y < (voidStartY == null ? nativeBoundary : voidStartY);
        }
    }

    private record Rules(Map<World.Environment, Rule> dimensions, Map<String, Map<World.Environment, Rule>> worlds,
                         boolean customBuild, boolean customVoid) {
        Rule resolve(World.Environment environment, String name) {
            Map<World.Environment, Rule> overrides = worlds.get(name);
            return (overrides == null ? dimensions : overrides).get(environment);
        }
    }

    private static volatile Rules rules = new Rules(defaults(), Map.of(), false, false);

    private static Map<World.Environment, Rule> defaults() {
        Map<World.Environment, Rule> result = new EnumMap<>(World.Environment.class);
        for (World.Environment env : World.Environment.values()) {
            int floor = env == World.Environment.NORMAL ? -64 : 0;
            int roof = switch (env) { case NETHER -> 128; case NORMAL -> 320; case THE_END -> 256; default -> Integer.MAX_VALUE; };
            result.put(env, new Rule(true, roof, true, floor, true, null));
        }
        return Map.copyOf(result);
    }

    private static String key(World.Environment env) {
        return switch (env) { case NORMAL -> "overworld"; case NETHER -> "nether"; case THE_END -> "end"; default -> "custom"; };
    }

    public static void addDefaults(YamlConfiguration config) {
        for (var entry : defaults().entrySet()) {
            String path = "settings.world-rules." + key(entry.getKey()) + ".";
            Rule value = entry.getValue();
            config.addDefault(path + "build-above-roof", value.roofBuilding());
            config.addDefault(path + "roof-y", value.roofY());
            config.addDefault(path + "build-below-bedrock", value.belowBedrockBuilding());
            config.addDefault(path + "bedrock-floor-y", value.floorY());
            config.addDefault(path + "void-damage", value.voidDamage());
            config.addDefault(path + "void-damage-start-y", "native");
        }
        if (!config.contains("settings.world-rules.worlds", true)) config.createSection("settings.world-rules.worlds");
    }

    public static void load(YamlConfiguration config) {
        Map<World.Environment, Rule> resolved = new EnumMap<>(World.Environment.class);
        for (var entry : defaults().entrySet()) {
            resolved.put(entry.getKey(), read(config.getConfigurationSection("settings.world-rules." + key(entry.getKey())), entry.getValue()));
        }
        Map<String, Map<World.Environment, Rule>> worlds = new HashMap<>();
        ConfigurationSection configured = config.getConfigurationSection("settings.world-rules.worlds");
        if (configured != null) {
            configured.getValues(false).forEach((name, value) -> {
                if (!(value instanceof ConfigurationSection section)) throw new IllegalArgumentException("World rule must be a section: " + name);
                Map<World.Environment, Rule> perDimension = new EnumMap<>(World.Environment.class);
                resolved.forEach((env, rule) -> perDimension.put(env, read(section, rule)));
                worlds.put(name, Map.copyOf(perDimension));
            });
        }
        var all = new java.util.ArrayList<>(resolved.values());
        worlds.values().forEach(perDimension -> all.addAll(perDimension.values()));
        rules = new Rules(Map.copyOf(resolved), Map.copyOf(worlds),
            all.stream().anyMatch(rule -> !rule.roofBuilding() || !rule.belowBedrockBuilding()),
            all.stream().anyMatch(rule -> !rule.voidDamage() || rule.voidStartY() != null));
    }

    private static Rule read(ConfigurationSection section, Rule fallback) {
        if (section == null) return fallback;
        return new Rule(bool(section, "build-above-roof", fallback.roofBuilding()),
            integer(section, "roof-y", fallback.roofY()),
            bool(section, "build-below-bedrock", fallback.belowBedrockBuilding()),
            integer(section, "bedrock-floor-y", fallback.floorY()),
            bool(section, "void-damage", fallback.voidDamage()),
            voidStart(section, fallback.voidStartY()));
    }

    private static Integer voidStart(ConfigurationSection section, Integer fallback) {
        Object value = section.get("void-damage-start-y");
        if (value == null) return fallback;
        if ("native".equals(value)) return null;
        if (value instanceof Integer i) return i;
        throw new IllegalArgumentException("Expected native or integer: " + section.getCurrentPath() + ".void-damage-start-y");
    }

    private static boolean bool(ConfigurationSection section, String path, boolean fallback) {
        Object value = section.get(path);
        if (value == null) return fallback;
        if (value instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean: " + section.getCurrentPath() + "." + path);
    }

    private static Integer integer(ConfigurationSection section, String path, Integer fallback) {
        Object value = section.get(path);
        if (value == null) return fallback;
        if (value instanceof Integer i) return i;
        throw new IllegalArgumentException("Expected integer: " + section.getCurrentPath() + "." + path);
    }

    public static Rule resolve(World.Environment environment, String name) {
        return rules.resolve(environment, name);
    }

    public static boolean permitsBuild(World world, int y) {
        Rules current = rules;
        return !current.customBuild() || current.resolve(world.getEnvironment(), world.getName()).permitsBuild(y);
    }

    public static boolean damagesBelow(World world, double y, double nativeBoundary) {
        Rules current = rules;
        return !current.customVoid() ? y < nativeBoundary : current.resolve(world.getEnvironment(), world.getName()).damagesBelow(y, nativeBoundary);
    }
}
