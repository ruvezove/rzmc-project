package org.purpurmc.purpur.command;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.purpurmc.purpur.RzmcConfig;

/** A single bounded administrative job, using the normal native asynchronous chunk scheduler. */
public final class WorldGenCommand extends Command {
    private static final int MAX_WORLDS = 8;
    private static WorldGenPlan.Shape shape = WorldGenPlan.Shape.SQUARE;
    private static WorldGenPlan.Method method = WorldGenPlan.Method.REGION;
    private static List<UUID> worlds = List.of();
    private static Integer centerX, centerZ;
    private static int width = 50, depth = 50;
    private static Job job;
    private static boolean restored;
    private static CompletableFuture<Boolean> checkpointRemoval;
    private static boolean completeOnRemoval;
    private static String lastOutcome = "No active job.";

    public WorldGenCommand() {
        super("worldgen");
        setPermission("bukkit.command.worldgen");
        this.description = "Bounded native world pre-generation";
        this.usageMessage = "/worldgen <generate|select|pause|resume|stop|status>";
    }

    private record Selection(List<WorldGenPlan.Anchor> anchors, int width, int depth, WorldGenPlan.Shape shape, WorldGenPlan.Method method) {}

    private static final class Job {
        final List<WorldGenPlan.Target> targets;
        int completed;
        boolean running;
        boolean stopping;
        boolean cleanupFailed;
        CompletableFuture<Chunk> pending;
        String error;

        Job(Selection selection) {
            for (WorldGenPlan.Anchor anchor : selection.anchors) validateBorder(anchor, selection.width, selection.depth);
            targets = WorldGenPlan.create(selection.anchors, selection.width, selection.depth, selection.shape, selection.method, RzmcConfig.rzmcWorldGenMaxChunks);
            if (targets.isEmpty()) throw new IllegalArgumentException("Selection contains no chunks.");
        }
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        if (!testPermission(sender)) return true;
        if (!Bukkit.isPrimaryThread() || MinecraftServer.getServer().hasStopped()) {
            sender.sendMessage("World generation commands must run on the server thread.");
            return true;
        }
        try {
            String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
            if (!RzmcConfig.rzmcWorldGenEnabled && (action.equals("generate") || action.equals("resume"))) {
                sender.sendMessage("Native world generation is disabled in rzmc.yml.");
                return true;
            }
            if (checkpointRemoval != null) {
                sender.sendMessage("World generation checkpoint is being cleared; no new chunks will be dispatched.");
                return true;
            }
            if (!restored && job == null && args.length == 1 && (action.equals("stop") || action.equals("cancel"))) {
                scheduleRemoval(null, false);
                sender.sendMessage("Stopping any saved job; no chunks will be erased.");
                return true;
            }
            if (!restored && job == null && args.length == 1 && action.equals("pause")) {
                sender.sendMessage("Any saved job is already paused until an explicit resume.");
                return true;
            }
            restore();
            if (!action.equals("select") && !action.equals("generate") && args.length != 1 && args.length != 0) {
                throw new IllegalArgumentException(usageMessage);
            }
            switch (action) {
                case "select" -> select(sender, args);
                case "generate" -> generate(sender, args);
                case "pause" -> {
                    Job current = active();
                    if (current.stopping) throw new IllegalArgumentException("Job is stopping.");
                    current.running = false;
                    sender.sendMessage("Paused. Any already dispatched chunk may finish.");
                }
                case "resume" -> {
                    Job current = active();
                    if (current.stopping || current.completed == current.targets.size()) throw new IllegalArgumentException("Job is finishing; use stop if needed.");
                    current.error = null;
                    current.running = true;
                    sender.sendMessage("Resumed world generation.");
                }
                case "stop", "cancel" -> {
                    Job current = active();
                    current.running = false;
                    current.stopping = true;
                    sender.sendMessage(current.pending == null ? "Stopping job." : "Stopping after the current chunk request finishes.");
                    if (current.pending == null) scheduleRemoval(current, false);
                }
                case "status" -> status(sender);
                default -> throw new IllegalArgumentException(usageMessage);
            }
        } catch (IllegalArgumentException ex) {
            sender.sendMessage(ex.getMessage());
        } catch (IOException ex) {
            Bukkit.getLogger().log(Level.WARNING, "RZMC world generation checkpoint operation failed", ex);
            sender.sendMessage("World generation checkpoint could not be read or written; see server log. No new job started.");
        }
        return true;
    }

    private static Job active() {
        if (job == null) throw new IllegalArgumentException("No active job.");
        return job;
    }

    private static List<World> selectedWorlds(CommandSender sender) {
        if (worlds.isEmpty()) {
            List<World> loaded = Bukkit.getWorlds();
            if (loaded.isEmpty()) throw new IllegalArgumentException("No loaded worlds.");
            return List.of(sender instanceof Player player ? player.getWorld() : loaded.getFirst());
        }
        return worlds.stream().map(WorldGenCommand::loadedWorld).toList();
    }

    private static World loadedWorld(UUID id) {
        World world = Bukkit.getWorld(id);
        if (world == null) throw new IllegalArgumentException("A selected world is not loaded: " + id);
        return world;
    }

    private static void select(CommandSender sender, String[] args) {
        if (args.length == 1) {
            sender.sendMessage("Selection: " + token(shape) + " " + width + "x" + depth + ", " + token(method)
                + ", worlds=" + selectedWorlds(sender).stream().map(World::getName).toList()
                + ", center=" + (centerX == null ? "spawn" : centerX + "," + centerZ));
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "shape" -> {
                if (args.length != 3) throw new IllegalArgumentException("Usage: /worldgen select shape <shape>");
                shape = parse(WorldGenPlan.Shape.class, args[2]);
            }
            case "method" -> {
                if (args.length != 3) throw new IllegalArgumentException("Usage: /worldgen select method <method>");
                method = parse(WorldGenPlan.Method.class, args[2]);
            }
            case "world", "worlds" -> {
                if (args.length < 3 || args.length > MAX_WORLDS + 2 || (args[1].equalsIgnoreCase("world") && args.length != 3)) {
                    throw new IllegalArgumentException("Select between 1 and " + MAX_WORLDS + " loaded worlds.");
                }
                List<UUID> ids = new ArrayList<>();
                for (int i = 2; i < args.length; i++) {
                    World world = Bukkit.getWorld(args[i]);
                    if (world == null) throw new IllegalArgumentException("Unknown or unloaded world: " + args[i]);
                    if (!ids.contains(world.getUID())) ids.add(world.getUID());
                }
                worlds = List.copyOf(ids);
            }
            case "center" -> {
                if (args.length != 4) throw new IllegalArgumentException("Usage: /worldgen select center <x> <z>");
                int x = Integer.parseInt(args[2]), z = Integer.parseInt(args[3]);
                if (Math.abs((long) x) >= 29_999_984 || Math.abs((long) z) >= 29_999_984) throw new IllegalArgumentException("Center outside native coordinate range.");
                centerX = x;
                centerZ = z;
            }
            case "spawn" -> {
                if (args.length != 2) throw new IllegalArgumentException("Usage: /worldgen select spawn");
                centerX = centerZ = null;
            }
            default -> throw new IllegalArgumentException("Usage: /worldgen select [shape|method|world|worlds|center|spawn]");
        }
        sender.sendMessage("Selection updated; any existing job is unchanged.");
    }

    private static void generate(CommandSender sender, String[] args) throws IOException {
        if (job != null) throw new IllegalArgumentException("An existing job must finish or be stopped first.");
        if (args.length != 1 && args.length != 3) {
            throw new IllegalArgumentException("Usage: /worldgen generate [<width> <depth>]. Normal player chunk delivery is unchanged.");
        }
        int w = args.length == 3 ? Integer.parseInt(args[1]) : width;
        int d = args.length == 3 ? Integer.parseInt(args[2]) : depth;
        List<WorldGenPlan.Anchor> anchors = new ArrayList<>();
        for (World world : selectedWorlds(sender)) {
            Location spawn = world.getSpawnLocation();
            anchors.add(new WorldGenPlan.Anchor(world.getUID(), centerX == null ? spawn.getBlockX() : centerX,
                centerZ == null ? spawn.getBlockZ() : centerZ));
        }
        Selection selection = new Selection(List.copyOf(anchors), w, d, shape, method);
        Job next = new Job(selection);
        checkpoint(selection);
        width = w;
        depth = d;
        next.running = true;
        job = next;
        sender.sendMessage("Started native preparation of " + next.targets.size() + " chunks in " + anchors.size() + " world(s).");
    }

    private static void validateBorder(WorldGenPlan.Anchor anchor, int width, int depth) {
        WorldGenPlan.Bounds area = WorldGenPlan.bounds(anchor, width, depth);
        WorldBorder border = loadedWorld(anchor.world()).getWorldBorder();
        Location center = border.getCenter();
        double radius = border.getSize() / 2;
        if (area.minX() < center.getX() - radius || area.maxX() > center.getX() + radius
            || area.minZ() < center.getZ() - radius || area.maxZ() > center.getZ() + radius) {
            throw new IllegalArgumentException("Selection leaves the world border.");
        }
    }

    private static boolean intersectsBorder(World world, WorldGenPlan.Target target) {
        WorldBorder border = world.getWorldBorder();
        Location center = border.getCenter();
        double radius = border.getSize() / 2;
        int x = target.x() * 16, z = target.z() * 16;
        return x + 16 > center.getX() - radius && x < center.getX() + radius
            && z + 16 > center.getZ() - radius && z < center.getZ() + radius;
    }

    private static void status(CommandSender sender) {
        Job current = job;
        if (current == null) {
            sender.sendMessage(lastOutcome);
            return;
        }
        String state = current.stopping ? "stopping" : current.running ? "running" : "paused";
        sender.sendMessage("World generation: " + state + ", prepared " + current.completed + "/" + current.targets.size()
            + ", remaining " + (current.targets.size() - current.completed) + (current.pending == null ? "" : " (one in flight)")
            + (current.error == null ? "" : "; " + current.error));
        for (int start = 0; start < current.targets.size();) {
            UUID world = current.targets.get(start).world();
            int end = start + 1;
            while (end < current.targets.size() && current.targets.get(end).world().equals(world)) end++;
            World loaded = Bukkit.getWorld(world);
            sender.sendMessage("  " + (loaded == null ? world : loaded.getName()) + ": "
                + Math.max(0, Math.min(end, current.completed) - start) + "/" + (end - start));
            start = end;
        }
    }

    public static boolean hasActiveTask() {
        return checkpointRemoval != null || (job != null && (job.pending != null || (RzmcConfig.rzmcWorldGenEnabled && (job.running || job.stopping))));
    }

    public static void tick(BooleanSupplier haveTime) {
        Job current = job;
        if (current == null && checkpointRemoval == null) return;
        if (MinecraftServer.getServer().hasStopped()) return;
        if (checkpointRemoval != null) {
            pollRemoval();
            return;
        }
        if (!RzmcConfig.rzmcWorldGenEnabled) current.running = false;
        if (current.pending != null) {
            if (!current.pending.isDone()) return;
            try {
                Chunk chunk = current.pending.join();
                WorldGenPlan.Target target = current.targets.get(current.completed);
                if (chunk == null || Bukkit.getWorld(target.world()) == null || !chunk.getWorld().getUID().equals(target.world())
                    || chunk.getX() != target.x() || chunk.getZ() != target.z()) {
                    throw new IllegalStateException("Native chunk request no longer matches a loaded selected world.");
                }
                current.completed++;
            } catch (RuntimeException ex) {
                current.running = false;
                current.error = "Native chunk request failed. Resume to retry the same chunk.";
                Bukkit.getLogger().log(Level.WARNING, "RZMC world generation paused", ex);
            } finally {
                current.pending = null;
            }
        }
        if (current.stopping || (current.completed == current.targets.size() && !current.cleanupFailed)) {
            scheduleRemoval(current, !current.stopping);
            return;
        }
        if (!current.running || !haveTime.getAsBoolean()) return;
        WorldGenPlan.Target target = current.targets.get(current.completed);
        try {
            World world = loadedWorld(target.world());
            if (!intersectsBorder(world, target)) throw new IllegalArgumentException("The world border changed.");
            current.pending = world.getChunkAtAsync(target.x(), target.z(), true);
        } catch (RuntimeException ex) {
            current.running = false;
            current.error = "Chunk preparation paused; check loaded world and world border, then resume.";
            Bukkit.getLogger().log(Level.WARNING, "RZMC world generation paused", ex);
        }
    }

    private static Path checkpointPath() {
        return MinecraftServer.getServer().getServerDirectory().resolve("rzmc-worldgen.task");
    }

    private static void scheduleRemoval(Job current, boolean complete) {
        Path path = checkpointPath();
        completeOnRemoval = complete;
        if (current != null) current.running = false;
        try {
            checkpointRemoval = CompletableFuture.supplyAsync(() -> {
                try {
                    return Files.deleteIfExists(path);
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, Util.ioPool());
        } catch (RuntimeException ex) {
            removalFailed(current, ex);
        }
    }

    private static void pollRemoval() {
        if (!checkpointRemoval.isDone()) return;
        Job current = job;
        try {
            boolean removed = checkpointRemoval.join();
            lastOutcome = current == null ? (removed ? "Stopped saved job. No chunks were erased." : "No active job.")
                : (completeOnRemoval ? "Completed" : "Stopped") + " world generation: " + current.completed + "/" + current.targets.size()
                    + " chunks prepared. Normal server saving remains responsible for persistence.";
            job = null;
            restored = true;
            Bukkit.getLogger().info(lastOutcome);
        } catch (RuntimeException ex) {
            removalFailed(current, ex);
        } finally {
            checkpointRemoval = null;
        }
    }

    private static void removalFailed(Job current, RuntimeException ex) {
        lastOutcome = "Checkpoint could not be cleared; retry stop.";
        if (current != null) {
            current.running = current.stopping = false;
            current.cleanupFailed = true;
            current.error = lastOutcome;
        }
        Bukkit.getLogger().log(Level.WARNING, "RZMC world generation checkpoint could not be cleared", ex);
    }

    private static void checkpoint(Selection selection) throws IOException {
        Properties p = new Properties();
        p.setProperty("width", Integer.toString(selection.width));
        p.setProperty("depth", Integer.toString(selection.depth));
        p.setProperty("shape", selection.shape.name());
        p.setProperty("method", selection.method.name());
        p.setProperty("anchors", String.join(";", selection.anchors.stream().map(a -> a.world() + "," + a.x() + "," + a.z()).toList()));
        Path checkpoint = checkpointPath();
        Path temp = Files.createTempFile(checkpoint.toAbsolutePath().getParent(), "rzmc-worldgen-", ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(temp)) {
                p.store(out, "RZMC world generation plan; replay after restart verifies native chunks");
            }
            Files.move(temp, checkpoint, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void restore() throws IOException {
        if (restored) return;
        Path checkpoint = checkpointPath();
        if (!Files.exists(checkpoint, LinkOption.NOFOLLOW_LINKS)) {
            restored = true;
            return;
        }
        if (!Files.isRegularFile(checkpoint, LinkOption.NOFOLLOW_LINKS) || Files.size(checkpoint) > 4096) {
            throw new IOException("Invalid world generation checkpoint file");
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(checkpoint)) { p.load(in); }
        try {
            List<WorldGenPlan.Anchor> anchors = new ArrayList<>();
            for (String field : p.getProperty("anchors", "").split(";")) {
                String[] parts = field.split(",");
                if (parts.length != 3 || anchors.size() >= MAX_WORLDS) throw new IllegalArgumentException("Invalid checkpoint anchors.");
                UUID id = UUID.fromString(parts[0]);
                if (anchors.stream().anyMatch(a -> a.world().equals(id))) throw new IllegalArgumentException("Duplicate checkpoint world.");
                anchors.add(new WorldGenPlan.Anchor(id, Integer.parseInt(parts[1]), Integer.parseInt(parts[2])));
            }
            Selection selection = new Selection(List.copyOf(anchors), Integer.parseInt(p.getProperty("width", "0")),
                Integer.parseInt(p.getProperty("depth", "0")), parse(WorldGenPlan.Shape.class, p.getProperty("shape", "")),
                parse(WorldGenPlan.Method.class, p.getProperty("method", "")));
            Job recovered = new Job(selection);
            recovered.error = "Recovered paused plan; resume rechecks existing chunks from the start using normal generation.";
            job = recovered;
            restored = true;
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid or currently unavailable world generation checkpoint", ex);
        }
    }

    private static String token(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Expected one of: " + Arrays.stream(type.getEnumConstants()).map(WorldGenCommand::token).toList());
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args, Location location) {
        if (!testPermissionSilent(sender) || args.length == 0) return List.of();
        List<String> candidates = List.of();
        if (args.length == 1) candidates = List.of("generate", "select", "pause", "resume", "stop", "cancel", "status");
        else if (args[0].equalsIgnoreCase("select")) {
            if (args.length == 2) candidates = List.of("shape", "method", "world", "worlds", "center", "spawn");
            else if (args.length == 3 && args[1].equalsIgnoreCase("shape")) candidates = Arrays.stream(WorldGenPlan.Shape.values()).map(WorldGenCommand::token).toList();
            else if (args.length == 3 && args[1].equalsIgnoreCase("method")) candidates = Arrays.stream(WorldGenPlan.Method.values()).map(WorldGenCommand::token).toList();
            else if (Bukkit.isPrimaryThread() && ((args.length == 3 && args[1].equalsIgnoreCase("world")) || args[1].equalsIgnoreCase("worlds"))) candidates = Bukkit.getWorlds().stream().map(World::getName).toList();
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return candidates.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
