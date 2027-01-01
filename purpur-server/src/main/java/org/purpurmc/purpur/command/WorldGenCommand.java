package org.purpurmc.purpur.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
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
    private static String lastOutcome = "Нет активной задачи.";

    public WorldGenCommand() {
        super("worldgen");
        setPermission("bukkit.command.worldgen");
        this.description = "Предварительная генерация чанков";
        this.usageMessage = "/worldgen <generate|erase|loading|select|pause|resume|stop|status>";
    }

    /** Typed native command tree: client sees literals and argument placeholders. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        WorldGenCommand executor = new WorldGenCommand();
        com.mojang.brigadier.Command<CommandSourceStack> run = context -> executor.executeNative(context);
        var root = Commands.literal("worldgen")
            .requires(source -> source.getBukkitSender() != null && source.getBukkitSender().hasPermission("bukkit.command.worldgen"))
            .executes(run);
        var generate = Commands.literal("generate").executes(run);
        for (String action : List.of("on", "off", "toggle")) generate.then(Commands.literal(action).executes(run));
        generate.then(Commands.argument("width", IntegerArgumentType.integer(1))
            .then(Commands.argument("depth", IntegerArgumentType.integer(1)).executes(run)));
        root.then(generate);
        root.then(eraseCommand());
        var loading = Commands.literal("loading");
        for (String action : List.of("on", "off", "toggle")) loading.then(Commands.literal(action).executes(run));
        root.then(loading);
        var select = Commands.literal("select").executes(run);
        select.then(Commands.literal("shape").then(Commands.argument("shape", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(Arrays.stream(WorldGenPlan.Shape.values()).map(WorldGenCommand::token), builder)).executes(run)));
        select.then(Commands.literal("method").then(Commands.argument("method", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(Arrays.stream(WorldGenPlan.Method.values()).map(WorldGenCommand::token), builder)).executes(run)));
        select.then(Commands.literal("world").then(Commands.argument("world", StringArgumentType.word())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(Bukkit.getWorlds().stream().map(World::getName), builder)).executes(run)));
        select.then(Commands.literal("worlds").then(Commands.argument("worlds", StringArgumentType.greedyString())
            .suggests((context, builder) -> SharedSuggestionProvider.suggest(Bukkit.getWorlds().stream().map(World::getName),
                builder.createOffset(builder.getInput().lastIndexOf(' ') + 1))).executes(run)));
        select.then(Commands.literal("center").then(Commands.argument("x", IntegerArgumentType.integer())
            .then(Commands.argument("z", IntegerArgumentType.integer()).executes(run))));
        select.then(Commands.literal("spawn").executes(run));
        root.then(select);
        for (String action : List.of("pause", "resume", "stop", "cancel", "status")) root.then(Commands.literal(action).executes(run));
        dispatcher.register(root);
    }

    public static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> eraseCommand() {
        WorldGenCommand executor = new WorldGenCommand();
        return Commands.literal("erase")
            .requires(source -> source.getBukkitSender() != null && source.getBukkitSender().hasPermission("bukkit.command.worldgen"))
            .then(Commands.argument("width", IntegerArgumentType.integer(1))
                .then(Commands.argument("depth", IntegerArgumentType.integer(1))
                    .executes(executor::executeNative)
                    .then(Commands.literal("force").executes(executor::executeNative))));
    }

    private int executeNative(CommandContext<CommandSourceStack> context) {
        String[] words = context.getInput().substring(context.getRange().getStart()).strip().split("\\s+");
        return this.execute(context.getSource().getBukkitSender(), words[0], Arrays.copyOfRange(words, 1, words.length)) ? 1 : 0;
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
            if (targets.isEmpty()) throw new IllegalArgumentException("В выбранной области нет чанков.");
        }
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        if (!testPermission(sender)) return true;
        if (!Bukkit.isPrimaryThread() || MinecraftServer.getServer().hasStopped()) {
            sender.sendMessage("Команды предгенерации выполняются в основном потоке сервера.");
            return true;
        }
        try {
            String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
            if (action.equals("loading") && args.length == 2) {
                String mode = args[1].toLowerCase(Locale.ROOT);
                if (!List.of("on", "off", "toggle").contains(mode)) throw new IllegalArgumentException("/worldgen loading <on|off|toggle>");
                boolean enabled = mode.equals("on") || (mode.equals("toggle") && !RzmcConfig.rzmcChunkLoadingEnabled);
                if (!saveSwitch(sender, false, enabled)) return true;
                sender.sendMessage(RzmcConfig.rzmcChunkLoadingEnabled ? "Отправка чанков игрокам включена."
                    : "Отправка новых пакетов чанков игрокам отключена. Уже полученные чанки не удаляются.");
                return true;
            }
            if (action.equals("generate") && args.length == 2) {
                String mode = args[1].toLowerCase(Locale.ROOT);
                if (List.of("on", "off", "toggle").contains(mode)) {
                    boolean enabled = mode.equals("on") || (mode.equals("toggle") && !RzmcConfig.rzmcWorldGenEnabled);
                    if (!saveSwitch(sender, true, enabled)) return true;
                    if (!enabled && job != null) job.running = false;
                    sender.sendMessage(enabled ? "Генерация новых чанков включена. Для предгенерации: /worldgen generate."
                        : "Генерация новых чанков игроками и предгенерация отключены. Уже начатая работа может завершиться.");
                    return true;
                }
            }
            if (!RzmcConfig.rzmcWorldGenEnabled && (action.equals("generate") || action.equals("resume"))) {
                sender.sendMessage("Предгенерация отключена. Включите: /worldgen generate on.");
                return true;
            }
            if (checkpointRemoval != null) {
                sender.sendMessage("Сохранённая задача удаляется. Новые чанки пока не генерируются.");
                return true;
            }
            if (!restored && job == null && args.length == 1 && (action.equals("stop") || action.equals("cancel"))) {
                scheduleRemoval(null, false);
                sender.sendMessage("Останавливаю сохранённую задачу. Чанки не удаляются.");
                return true;
            }
            if (!restored && job == null && args.length == 1 && action.equals("pause")) {
                sender.sendMessage("Сохранённая задача уже на паузе. Для продолжения: /worldgen resume.");
                return true;
            }
            restore();
            if (!action.equals("select") && !action.equals("generate") && !action.equals("erase") && args.length != 1 && args.length != 0) {
                throw new IllegalArgumentException(usageMessage);
            }
            switch (action) {
                case "select" -> select(sender, args);
                case "generate" -> generate(sender, args);
                case "erase" -> erase(sender, args);
                case "pause" -> {
                    Job current = active();
                    if (current.stopping) throw new IllegalArgumentException("Задача останавливается.");
                    current.running = false;
                    sender.sendMessage("Пауза. Уже начатый чанк может завершиться.");
                }
                case "resume" -> {
                    Job current = active();
                    if (current.stopping || current.completed == current.targets.size()) throw new IllegalArgumentException("Задача завершается; при необходимости используйте /worldgen stop.");
                    current.error = null;
                    current.running = true;
                    sender.sendMessage("Предгенерация продолжена.");
                }
                case "stop", "cancel" -> {
                    Job current = active();
                    current.running = false;
                    current.stopping = true;
                    sender.sendMessage(current.pending == null ? "Останавливаю задачу." : "Задача остановится после завершения текущего чанка.");
                    if (current.pending == null) scheduleRemoval(current, false);
                }
                case "status" -> status(sender);
                default -> throw new IllegalArgumentException(usageMessage);
            }
        } catch (NumberFormatException ex) {
            sender.sendMessage("Укажите целое число в допустимом диапазоне.");
        } catch (IllegalArgumentException ex) {
            sender.sendMessage(ex.getMessage());
        } catch (IOException ex) {
            Bukkit.getLogger().log(Level.WARNING, "RZMC world generation checkpoint operation failed", ex);
            sender.sendMessage("Не удалось прочитать или сохранить задачу. Подробности в журнале; новая задача не запущена.");
        }
        return true;
    }

    private static boolean saveSwitch(CommandSender sender, boolean generation, boolean enabled) {
        try {
            RzmcConfig.setWorldGenSwitch(generation, enabled);
            return true;
        } catch (IOException ex) {
            Bukkit.getLogger().log(Level.WARNING, "RZMC worldgen switch persistence failed", ex);
            sender.sendMessage("Не удалось сохранить настройку в rzmc.yml. Состояние не изменено.");
            return false;
        }
    }

    private static Job active() {
        if (job == null) throw new IllegalArgumentException("Нет активной задачи.");
        return job;
    }

    private static List<World> selectedWorlds(CommandSender sender) {
        if (worlds.isEmpty()) {
            List<World> loaded = Bukkit.getWorlds();
            if (loaded.isEmpty()) throw new IllegalArgumentException("Нет загруженных миров.");
            return List.of(sender instanceof Player player ? player.getWorld() : loaded.getFirst());
        }
        return worlds.stream().map(WorldGenCommand::loadedWorld).toList();
    }

    private static World loadedWorld(UUID id) {
        World world = Bukkit.getWorld(id);
        if (world == null) throw new IllegalArgumentException("Выбранный мир не загружен: " + id);
        return world;
    }

    private static void select(CommandSender sender, String[] args) {
        if (args.length == 1) {
            sender.sendMessage("Выбор: " + token(shape) + " " + width + "x" + depth + ", " + token(method)
                + ", миры=" + selectedWorlds(sender).stream().map(World::getName).toList()
                + ", центр=" + (centerX == null ? "спавн" : centerX + "," + centerZ));
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "shape" -> {
                if (args.length != 3) throw new IllegalArgumentException("Использование: /worldgen select shape <shape>");
                shape = parse(WorldGenPlan.Shape.class, args[2]);
            }
            case "method" -> {
                if (args.length != 3) throw new IllegalArgumentException("Использование: /worldgen select method <method>");
                method = parse(WorldGenPlan.Method.class, args[2]);
            }
            case "world", "worlds" -> {
                if (args.length < 3 || args.length > MAX_WORLDS + 2 || (args[1].equalsIgnoreCase("world") && args.length != 3)) {
                    throw new IllegalArgumentException("Выберите от 1 до " + MAX_WORLDS + " загруженных миров.");
                }
                List<UUID> ids = new ArrayList<>();
                for (int i = 2; i < args.length; i++) {
                    World world = Bukkit.getWorld(args[i]);
                    if (world == null) throw new IllegalArgumentException("Неизвестный или незагруженный мир: " + args[i]);
                    if (!ids.contains(world.getUID())) ids.add(world.getUID());
                }
                worlds = List.copyOf(ids);
            }
            case "center" -> {
                if (args.length != 4) throw new IllegalArgumentException("Использование: /worldgen select center <x> <z>");
                int x = Integer.parseInt(args[2]), z = Integer.parseInt(args[3]);
                if (Math.abs((long) x) >= 29_999_984 || Math.abs((long) z) >= 29_999_984) throw new IllegalArgumentException("Центр выходит за допустимый диапазон координат.");
                centerX = x;
                centerZ = z;
            }
            case "spawn" -> {
                if (args.length != 2) throw new IllegalArgumentException("Использование: /worldgen select spawn");
                centerX = centerZ = null;
            }
            default -> throw new IllegalArgumentException("Использование: /worldgen select [shape|method|world|worlds|center|spawn]");
        }
        sender.sendMessage("Выбор обновлён. Уже начатая задача не изменена.");
    }

    private static void generate(CommandSender sender, String[] args) throws IOException {
        if (WorldGenErase.pending(MinecraftServer.getServer().storageSource)) {
            throw new IllegalArgumentException("Запланировано удаление чанков при следующем запуске.");
        }
        if (job != null) throw new IllegalArgumentException("Сначала дождитесь завершения или остановите текущую задачу.");
        if (args.length != 1 && args.length != 3) {
            throw new IllegalArgumentException("Использование: /worldgen generate [<width> <depth> | on | off | toggle].");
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
        sender.sendMessage("Начата предгенерация: " + next.targets.size() + " чанков, миров: " + anchors.size() + ".");
    }

    private static void erase(CommandSender sender, String[] args) throws IOException {
        if (args.length != 3 && (args.length != 4 || !args[3].equalsIgnoreCase("force"))) {
            throw new IllegalArgumentException("/worldgen erase <width> <depth> [force]");
        }
        if (job != null) throw new IllegalArgumentException("Сначала остановите текущую задачу предгенерации.");
        int w = Integer.parseInt(args[1]), d = Integer.parseInt(args[2]);
        List<WorldGenPlan.Anchor> anchors = new ArrayList<>();
        for (World world : selectedWorlds(sender)) {
            Location spawn = world.getSpawnLocation();
            anchors.add(new WorldGenPlan.Anchor(world.getUID(), centerX == null ? spawn.getBlockX() : centerX,
                centerZ == null ? spawn.getBlockZ() : centerZ));
        }
        Job selection = new Job(new Selection(List.copyOf(anchors), w, d, shape, method));
        if (args.length == 3) {
            sender.sendMessage("ВНИМАНИЕ: будут УДАЛЕНЫ целые чанки, постройки, сущности и точки интереса: "
                + selection.targets.size() + " чанков в " + selectedWorlds(sender).stream().map(World::getName).toList()
                + ". Удаление только при следующем запуске, с резервной копией. Для подтверждения: /worldgen erase "
                + w + " " + d + " force");
            return;
        }
        var storage = MinecraftServer.getServer().storageSource;
        var targets = new ArrayList<WorldGenErase.Target>();
        for (WorldGenPlan.Target target : selection.targets) {
            World world = loadedWorld(target.world());
            var dimension = ((org.bukkit.craftbukkit.CraftWorld) world).getHandle().dimension();
            if (!world.getWorldFolder().toPath().toRealPath().equals(storage.getDimensionPath(dimension).toRealPath())) {
                throw new IllegalArgumentException("Мир не принадлежит текущему хранилищу сервера: " + world.getName());
            }
            // Refuse known player/spawn chunks even with force.
            Location spawn = world.getSpawnLocation();
            if ((spawn.getBlockX() >> 4) == target.x() && (spawn.getBlockZ() >> 4) == target.z()) {
                throw new IllegalArgumentException("Область содержит чанк спавна. Выберите другой центр.");
            }
            for (Player player : world.getPlayers()) {
                Location location = player.getLocation();
                if ((location.getBlockX() >> 4) == target.x() && (location.getBlockZ() >> 4) == target.z()) {
                    throw new IllegalArgumentException("Область содержит игрока: " + player.getName());
                }
            }
            targets.add(new WorldGenErase.Target(dimension, target.x(), target.z()));
        }
        WorldGenErase.schedule(storage, targets);
        sender.sendMessage("Удаление " + targets.size() + " чанков запланировано на следующий запуск. Сервер не перезапускается автоматически.");
    }

    private static void validateBorder(WorldGenPlan.Anchor anchor, int width, int depth) {
        WorldGenPlan.Bounds area = WorldGenPlan.bounds(anchor, width, depth);
        WorldBorder border = loadedWorld(anchor.world()).getWorldBorder();
        Location center = border.getCenter();
        double radius = border.getSize() / 2;
        if (area.minX() < center.getX() - radius || area.maxX() > center.getX() + radius
            || area.minZ() < center.getZ() - radius || area.maxZ() > center.getZ() + radius) {
            throw new IllegalArgumentException("Выбранная область выходит за границу мира.");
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
        if (WorldGenErase.pending(MinecraftServer.getServer().storageSource)) {
            sender.sendMessage("Удаление чанков запланировано на следующий запуск.");
        }
        sender.sendMessage("Генерация: " + (RzmcConfig.rzmcWorldGenEnabled ? "включена" : "отключена")
            + ", отправка чанков: " + (RzmcConfig.rzmcChunkLoadingEnabled ? "включена" : "отключена"));
        if (current == null) {
            sender.sendMessage(lastOutcome);
            return;
        }
        String state = current.stopping ? "остановка" : current.running ? "выполняется" : "пауза";
        sender.sendMessage("Предгенерация: " + state + ", готово " + current.completed + "/" + current.targets.size()
            + ", осталось " + (current.targets.size() - current.completed) + (current.pending == null ? "" : " (один чанк в работе)")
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
        return checkpointRemoval != null || (job != null && (job.pending != null || job.stopping || (RzmcConfig.rzmcWorldGenEnabled && job.running)));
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
                current.error = "Не удалось подготовить чанк. Продолжите задачу, чтобы повторить запрос.";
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
            if (!intersectsBorder(world, target)) throw new IllegalArgumentException("Граница мира изменилась.");
            current.pending = world.getChunkAtAsync(target.x(), target.z(), true);
        } catch (RuntimeException ex) {
            current.running = false;
            current.error = "Предгенерация приостановлена. Проверьте мир и границу, затем продолжите.";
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
            lastOutcome = current == null ? (removed ? "Сохранённая задача остановлена. Чанки не удалены." : "Нет активной задачи.")
                : (completeOnRemoval ? "Завершено" : "Остановлено") + "; предгенерация: " + current.completed + "/" + current.targets.size()
                    + " чанков подготовлено. Сохранение выполняется штатным механизмом сервера.";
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
        lastOutcome = "Не удалось удалить сохранённую задачу. Повторите /worldgen stop.";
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
            recovered.error = "Сохранённая задача восстановлена на паузе. При продолжении уже готовые чанки будут проверены повторно.";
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
            throw new IllegalArgumentException("Допустимые значения: " + Arrays.stream(type.getEnumConstants()).map(WorldGenCommand::token).toList());
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args, Location location) {
        if (!testPermissionSilent(sender) || args.length == 0) return List.of();
        List<String> candidates = List.of();
        if (args.length == 1) candidates = List.of("generate", "erase", "loading", "select", "pause", "resume", "stop", "cancel", "status");
        else if (args[0].equalsIgnoreCase("erase") && args.length == 4) candidates = List.of("force");
        else if (args[0].equalsIgnoreCase("generate") && args.length == 2) candidates = List.of("on", "off", "toggle");
        else if (args[0].equalsIgnoreCase("loading") && args.length == 2) candidates = List.of("on", "off", "toggle");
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
