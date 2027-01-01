package org.purpurmc.purpur.command;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.storage.LevelStorageSource;

/** Offline only: stage and verify every region before replacing any original. */
public final class WorldGenErase {
    private static final String TASK = "rzmc-worldgen-erase.task";
    private static final String INCOMPLETE = "rzmc-worldgen-erase-incomplete";
    private static final int MAX_TARGETS = 65536;
    public record Target(ResourceKey<Level> dimension, int x, int z) {}
    private record Region(Path path, ResourceKey<Level> dimension, String type) {}

    private WorldGenErase() {}

    public static boolean pending(LevelStorageSource.LevelStorageAccess access) {
        return !Files.notExists(access.getLevelDirectory().path().resolve(TASK), LinkOption.NOFOLLOW_LINKS);
    }

    public static void schedule(LevelStorageSource.LevelStorageAccess access, List<Target> targets) throws IOException {
        Path root = access.getLevelDirectory().path().toRealPath();
        Path task = root.resolve(TASK);
        if (!Files.notExists(task, LinkOption.NOFOLLOW_LINKS) || !Files.notExists(root.resolve(INCOMPLETE), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("An erase task already exists or needs recovery");
        }
        if (targets.isEmpty() || targets.size() > MAX_TARGETS) throw new IOException("Invalid erase target count");
        Path temporary = Files.createTempFile(root, "rzmc-erase-", ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
                out.writeInt(1);
                out.writeInt(targets.size());
                for (Target target : targets) {
                    out.writeUTF(target.dimension.identifier().toString());
                    out.writeInt(target.x);
                    out.writeInt(target.z);
                }
            }
            force(temporary);
            Files.move(temporary, task, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static void applyLocked(LevelStorageSource.LevelStorageAccess access) throws IOException {
        Path root = access.getLevelDirectory().path().toRealPath();
        Path task = root.resolve(TASK), incomplete = root.resolve(INCOMPLETE);
        if (!Files.notExists(incomplete, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("An interrupted erase requires backup recovery before startup");
        }
        if (Files.notExists(task, LinkOption.NOFOLLOW_LINKS)) return;
        if (!access.hasWorldData() || !Files.isRegularFile(task, LinkOption.NOFOLLOW_LINKS) || Files.size(task) > 16_777_216) {
            throw new IOException("Invalid erase task");
        }
        Set<Target> targets = new LinkedHashSet<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(task)))) {
            int version = in.readInt(), count = in.readInt();
            if (version != 1 || count < 1 || count > MAX_TARGETS) throw new IOException("Invalid erase manifest");
            for (int i = 0; i < count; i++) {
                var dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(in.readUTF()));
                int x = in.readInt(), z = in.readInt();
                if (Math.abs((long)x) > 1875000 || Math.abs((long)z) > 1875000) throw new IOException("Invalid chunk coordinate");
                if (!targets.add(new Target(dimension, x, z))) throw new IOException("Duplicate erase target");
            }
            if (in.read() != -1) throw new IOException("Unexpected erase manifest data");
        }

        Map<Region, List<ChunkPos>> regions = new LinkedHashMap<>();
        for (Target target : targets) {
            Path dimension = checked(root, access.getDimensionPath(target.dimension));
            if (!Files.isDirectory(dimension, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing dimension: " + dimension);
            for (String type : List.of("region", "entities", "poi")) {
                Path dir = checked(root, dimension.resolve(type));
                if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid region directory");
                int rx = target.x >> 5, rz = target.z >> 5;
                Path file = checked(root, dir.resolve("r." + rx + "." + rz + ".mca"));
                Path externalFile = checked(root, dir.resolve("c." + target.x + "." + target.z + ".mcc"));
                if (!Files.notExists(externalFile, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("External chunk payload is not eligible for erase");
                }
                if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid region file");
                Region key = new Region(file, target.dimension, type);
                regions.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new ChunkPos(target.x, target.z));
            }
        }

        Path backup = Files.createDirectory(root.resolve("rzmc-erase-backup-" + UUID.randomUUID()));
        Path originals = Files.createDirectory(backup.resolve("originals"));
        Path staged = Files.createDirectory(backup.resolve("staged"));
        Files.copy(task, backup.resolve(TASK));
        // All preparation is isolated. Failures here leave the live regions unchanged.
        for (var entry : regions.entrySet()) {
            Region region = entry.getKey();
            Path original = region.path;
            // External chunk payloads require their own transactional migration; refuse
            // rather than risk orphaning them or making an incomplete backup.
            try (DirectoryStream<Path> external = Files.newDirectoryStream(original.getParent(), "*.mcc")) {
                for (Path file : external) {
                    String[] parts = file.getFileName().toString().split("\\.");
                    if (parts.length != 4 || !parts[0].equals("c")) throw new IOException("Unknown external chunk file");
                    int x = Integer.parseInt(parts[1]), z = Integer.parseInt(parts[2]);
                    ChunkPos first = entry.getValue().getFirst();
                    if ((x >> 5) == (first.x() >> 5) && (z >> 5) == (first.z() >> 5)) {
                        throw new IOException("External chunk payload in selected region; erase refused: " + file);
                    }
                }
            }
            Path relative = root.relativize(original);
            Path copy = originals.resolve(relative), next = staged.resolve(relative);
            Files.createDirectories(copy.getParent());
            Files.createDirectories(next.getParent());
            Files.copy(original, copy);
            force(copy);
            if (Files.mismatch(original, copy) != -1) throw new IOException("Backup verification failed");
            Files.copy(copy, next);
            try (RegionFile file = new RegionFile(new RegionStorageInfo("rzmc-erase", region.dimension, region.type), next, next.getParent(), true)) {
                for (ChunkPos pos : entry.getValue()) file.clear(pos);
                for (ChunkPos pos : entry.getValue()) if (file.hasChunk(pos)) throw new IOException("Chunk erase verification failed");
                file.flush();
            }
            verifyOnlySelectedHeaders(copy, next, entry.getValue());
        }
        // Check every original again before starting the commit phase.
        for (Region region : regions.keySet()) {
            if (Files.mismatch(region.path, originals.resolve(root.relativize(region.path))) != -1) {
                throw new IOException("Region changed after backup");
            }
        }
        Files.writeString(incomplete, backup.getFileName().toString(), StandardOpenOption.CREATE_NEW);
        force(incomplete);
        for (Region region : regions.keySet()) {
            Path original = checked(root, region.path);
            Files.move(staged.resolve(root.relativize(original)), original, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
        // Retain the manifest with the complete backup. Do not retry an interrupted commit automatically.
        Files.move(task, backup.resolve("completed.task"), StandardCopyOption.ATOMIC_MOVE);
        Files.delete(incomplete);
    }

    private static Path checked(Path root, Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(root)) throw new IOException("Path is outside the locked world");
        Path current = root;
        for (Path part : root.relativize(normalized)) {
            current = current.resolve(part);
            if (!Files.notExists(current, LinkOption.NOFOLLOW_LINKS)
                && (Files.isSymbolicLink(current) || !current.toRealPath().equals(current))) {
                throw new IOException("Linked world storage is not eligible for erase");
            }
        }
        return normalized;
    }

    private static void force(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static void verifyOnlySelectedHeaders(Path original, Path staged, List<ChunkPos> positions) throws IOException {
        if (Files.size(original) != Files.size(staged)) throw new IOException("Unexpected region size change");
        BitSet selected = new BitSet(1024);
        for (ChunkPos pos : positions) selected.set((pos.x() & 31) + (pos.z() & 31) * 32);
        try (DataInputStream before = new DataInputStream(new BufferedInputStream(Files.newInputStream(original)));
             DataInputStream after = new DataInputStream(new BufferedInputStream(Files.newInputStream(staged)))) {
            for (int i = 0; i < 2048; i++) {
                int old = before.readInt(), current = after.readInt();
                if (selected.get(i & 1023)) {
                    if (i < 1024 && current != 0) throw new IOException("Selected chunk still exists");
                } else if (old != current) throw new IOException("Unselected region header changed");
            }
            byte[] a = new byte[65536], b = new byte[65536];
            int count;
            while ((count = before.readNBytes(a, 0, a.length)) != 0) {
                if (after.readNBytes(b, 0, count) != count || Arrays.mismatch(a, 0, count, b, 0, count) != -1) {
                    throw new IOException("Unexpected modification of region data");
                }
            }
            if (after.read() != -1) throw new IOException("Unexpected region data");
        }
    }
}
