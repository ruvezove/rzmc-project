package org.purpurmc.purpur.task;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.purpurmc.purpur.PurpurConfig;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.function.BiConsumer;

public class RamBarTask extends BossBarTask {
    private static RamBarTask instance;
    private static final MemoryUsage EMPTY = new MemoryUsage(0L, 0L, 0L, 0L);
    private volatile MemoryUsage heap = EMPTY;
    private int tick = 0;

    public static RamBarTask instance() {
        if (instance == null) {
            instance = new RamBarTask();
        }
        return instance;
    }

    @Override
    BossBar createBossBar() {
        return BossBar.bossBar(Component.text(""), 0.0F, getBossBarColor(instance().getPercent()), PurpurConfig.commandRamBarProgressOverlay);
    }

    @Override
    void updateBossBar(BossBar bossbar, Player player) {
        MemoryUsage sample = this.heap;
        float percent = percent(sample);
        bossbar.progress(percent);
        bossbar.color(getBossBarColor(percent));
        bossbar.name(title(sample, percent));
    }

    @Override
    BiConsumer<BossBar, Player> createUpdater() {
        if (getClass() != RamBarTask.class) {
            return super.createUpdater();
        }
        MemoryUsage sample = this.heap;
        float percent = percent(sample);
        BossBar.Color color = getBossBarColor(percent);
        Component title = title(sample, percent);
        return (bar, player) -> {
            bar.progress(percent);
            bar.color(color);
            bar.name(title);
        };
    }

    private Component title(MemoryUsage sample, float percent) {
        return MiniMessage.miniMessage().deserialize(PurpurConfig.commandRamBarTitle,
                Placeholder.component("allocated", formatValue(sample.getCommitted(), percent)),
                Placeholder.component("used", formatValue(sample.getUsed(), percent)),
                Placeholder.component("xmx", formatValue(sample.getMax(), percent)),
                Placeholder.component("xms", formatValue(sample.getInit(), percent)),
                Placeholder.unparsed("percent", ((int) (percent * 100)) + "%")
        );
    }

    @Override
    public void run() {
        if (++this.tick < PurpurConfig.commandRamBarTickInterval) {
            return;
        }
        this.tick = 0;

        // These values are also exposed through the public getters when no one is watching.
        this.heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        super.run();
    }

    private static float percent(MemoryUsage sample) {
        return sample == EMPTY ? 0.0F : Math.max(Math.min((float) sample.getUsed() / sample.getMax(), 1.0F), 0.0F);
    }

    private static BossBar.Color getBossBarColor(float percent) {
        if (percent < 0.5F) {
            return PurpurConfig.commandRamBarProgressColorGood;
        } else if (percent < 0.75F) {
            return PurpurConfig.commandRamBarProgressColorMedium;
        } else {
            return PurpurConfig.commandRamBarProgressColorLow;
        }
    }

    public Component format(long v) {
        return format(v, getPercent());
    }

    private Component formatValue(long v, float percent) {
        return getClass() == RamBarTask.class ? format(v, percent) : format(v);
    }

    private static Component format(long v, float percent) {
        String color;
        if (percent < 0.60F) {
            color = PurpurConfig.commandRamBarTextColorGood;
        } else if (percent < 0.85F) {
            color = PurpurConfig.commandRamBarTextColorMedium;
        } else {
            color = PurpurConfig.commandRamBarTextColorLow;
        }
        String value;
        if (v < 1024) {
            value = v + "B";
        } else {
            int z = (63 - Long.numberOfLeadingZeros(v)) / 10;
            value = String.format("%.1f%s", (double) v / (1L << (z * 10)), "BKMGTPE".charAt(z));
        }
        return MiniMessage.miniMessage().deserialize(color, Placeholder.unparsed("text", value));
    }

    public long getAllocated() {
        return this.heap.getCommitted();
    }

    public long getUsed() {
        return this.heap.getUsed();
    }

    public long getXmx() {
        return this.heap.getMax();
    }

    public long getXms() {
        return this.heap.getInit();
    }

    public float getPercent() {
        return percent(this.heap);
    }
}
