package org.purpurmc.purpur.task;

import net.kyori.adventure.bossbar.BossBar;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import org.purpurmc.purpur.util.MinecraftInternalPlugin;

public abstract class BossBarTask extends BukkitRunnable {
    private final Map<UUID, BossBar> bossbars = new ConcurrentHashMap<>();
    // BukkitRunnable keeps its first task even after cancellation. A later start needs a fresh schedule.
    private volatile BukkitTask currentTask;
    private int lastTaskId = -1;

    abstract BossBar createBossBar();

    abstract void updateBossBar(BossBar bossbar, Player player);

    // Created once for each pass, after finding a live subscriber. No player or bar is retained.
    BiConsumer<BossBar, Player> createUpdater() {
        return this::updateBossBar;
    }

    protected final boolean hasSubscribers() {
        return !this.bossbars.isEmpty();
    }

    @Override
    public void run() {
        if (!hasSubscribers()) return;
        BiConsumer<BossBar, Player> updater = null;
        Iterator<Map.Entry<UUID, BossBar>> iter = bossbars.entrySet().iterator();
        while (iter.hasNext()) {
            Map.Entry<UUID, BossBar> entry = iter.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) {
                bossbars.remove(entry.getKey(), entry.getValue());
                continue;
            }
            if (updater == null) {
                if (!iter.hasNext()) {
                    this.updateBossBar(entry.getValue(), player);
                    continue;
                }
                updater = this.createUpdater();
            }
            updater.accept(entry.getValue(), player);
        }
    }

    @Override
    public void cancel() {
        synchronized (this) {
            super.cancel();
            this.currentTask = null;
        }
        new HashSet<>(this.bossbars.keySet()).forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                removePlayer(player);
            }
        });
        this.bossbars.clear();
    }

    public boolean removePlayer(Player player) {
        BossBar bossbar = this.bossbars.remove(player.getUniqueId());
        if (bossbar != null) {
            player.hideBossBar(bossbar);
            return true;
        }
        return false;
    }

    public void addPlayer(Player player) {
        removePlayer(player);
        BossBar bossbar = createBossBar();
        this.bossbars.put(player.getUniqueId(), bossbar);
        this.updateBossBar(bossbar, player);
        player.showBossBar(bossbar);
    }

    public boolean hasPlayer(UUID uuid) {
        return this.bossbars.containsKey(uuid);
    }

    public boolean togglePlayer(Player player) {
        if (removePlayer(player)) {
            return false;
        }
        addPlayer(player);
        return true;
    }

    @Override
    public synchronized int getTaskId() {
        return this.lastTaskId == -1 ? super.getTaskId() : this.lastTaskId;
    }

    @Override
    public synchronized boolean isCancelled() {
        if (this.lastTaskId == -1) {
            return super.isCancelled();
        }
        return this.currentTask == null || this.currentTask.isCancelled();
    }

    public synchronized void start() {
        if (this.currentTask != null && !this.currentTask.isCancelled()) {
            return;
        }

        MinecraftInternalPlugin plugin = new MinecraftInternalPlugin();
        this.currentTask = this.lastTaskId == -1
            ? this.runTaskTimerAsynchronously(plugin, 1L, 1L)
            : Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, (Runnable) this, 1L, 1L);
        this.lastTaskId = this.currentTask.getTaskId();
    }

    public void stop() {
        if (this.currentTask != null) {
            cancel();
        }
    }

    public static void startAll() {
        RamBarTask.instance().start();
        TPSBarTask.instance().start();
        CompassTask.instance().start();
    }

    public static void stopAll() {
        RamBarTask.instance().stop();
        TPSBarTask.instance().stop();
        CompassTask.instance().stop();
    }

    public static void addToAll(ServerPlayer player) {
        Player bukkit = player.getBukkitEntity();
        if (player.ramBar()) {
            RamBarTask.instance().addPlayer(bukkit);
        }
        if (player.tpsBar()) {
            TPSBarTask.instance().addPlayer(bukkit);
        }
        if (player.compassBar()) {
            CompassTask.instance().addPlayer(bukkit);
        }
    }

    public static void removeFromAll(Player player) {
        RamBarTask.instance().removePlayer(player);
        TPSBarTask.instance().removePlayer(player);
        CompassTask.instance().removePlayer(player);
    }
}
