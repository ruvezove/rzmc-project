package org.purpurmc.purpur.task;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.purpurmc.purpur.PurpurConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.function.BiConsumer;

public class TPSBarTask extends BossBarTask {
    private static TPSBarTask instance;
    private volatile Sample current = new Sample(20.0D, 0.0D);
    private int tick = 0;

    public static TPSBarTask instance() {
        if (instance == null) {
            instance = new TPSBarTask();
        }
        return instance;
    }

    @Override
    BossBar createBossBar() {
        return BossBar.bossBar(Component.text(""), 0.0F, instance().current.getBossBarColor(0), PurpurConfig.commandTPSBarProgressOverlay);
    }

    @Override
    void updateBossBar(BossBar bossbar, Player player) {
        Sample sample = this.current;
        sample.render(bossbar, player.getPing(), sample.getTPSColor(), sample.getMSPTColor());
    }

    @Override
    BiConsumer<BossBar, Player> createUpdater() {
        if (getClass() != TPSBarTask.class) {
            return super.createUpdater();
        }
        Sample sample = this.current;
        Component tps = sample.getTPSColor();
        Component mspt = sample.getMSPTColor();
        return (bar, player) -> sample.render(bar, player.getPing(), tps, mspt);
    }

    private void sample() {
        double tps = Math.max(Math.min(Bukkit.getTPS()[0], 20.0D), 0.0D);
        this.current = new Sample(tps, Bukkit.getAverageTickTime());
    }

    @Override
    public void addPlayer(Player player) {
        // The first bar must not display the stale sample from the previous subscription.
        if (!hasSubscribers()) sample();
        super.addPlayer(player);
    }

    @Override
    public void run() {
        if (++tick < PurpurConfig.commandTPSBarTickInterval) {
            return;
        }
        tick = 0;

        if (!hasSubscribers()) return;
        sample();
        super.run();
    }

    private record Sample(double tps, double mspt) {
        private void render(BossBar bossbar, int ping, Component tpsText, Component msptText) {
            bossbar.progress(getBossBarProgress(ping));
            bossbar.color(getBossBarColor(ping));
            bossbar.name(MiniMessage.miniMessage().deserialize(PurpurConfig.commandTPSBarTitle,
                    Placeholder.component("tps", tpsText),
                    Placeholder.component("mspt", msptText),
                    Placeholder.component("ping", getPingColor(ping))
            ));
        }

        private float getBossBarProgress(int ping) {
            if (PurpurConfig.commandTPSBarProgressFillMode == FillMode.PING) {
                // Proposal: fill increases with latency, reaching 100% at the existing low threshold.
                return Math.clamp(ping / 200.0F, 0.0F, 1.0F);
            }
            if (PurpurConfig.commandTPSBarProgressFillMode == FillMode.MSPT) {
                return Math.max(Math.min((float) mspt / 50.0F, 1.0F), 0.0F);
            } else {
                return Math.max(Math.min((float) tps / 20.0F, 1.0F), 0.0F);
            }
        }

        private BossBar.Color getBossBarColor(int ping) {
            if (isGood(PurpurConfig.commandTPSBarProgressFillMode, ping)) {
                return PurpurConfig.commandTPSBarProgressColorGood;
            } else if (isMedium(PurpurConfig.commandTPSBarProgressFillMode, ping)) {
                return PurpurConfig.commandTPSBarProgressColorMedium;
            } else {
                return PurpurConfig.commandTPSBarProgressColorLow;
            }
        }

        private boolean isGood(FillMode mode) {
            return isGood(mode, 0);
        }

        private boolean isGood(FillMode mode, int ping) {
            if (mode == FillMode.MSPT) {
                return mspt < 40;
            } else if (mode == FillMode.TPS) {
                return tps >= 19;
            } else if (mode == FillMode.PING) {
                return ping < 100;
            } else {
                return false;
            }
        }

        private boolean isMedium(FillMode mode) {
            return isMedium(mode, 0);
        }

        private boolean isMedium(FillMode mode, int ping) {
            if (mode == FillMode.MSPT) {
                return mspt < 50;
            } else if (mode == FillMode.TPS) {
                return tps >= 15;
            } else if (mode == FillMode.PING) {
                return ping < 200;
            } else {
                return false;
            }
        }

        private Component getTPSColor() {
            String color;
            if (isGood(FillMode.TPS)) {
                color = PurpurConfig.commandTPSBarTextColorGood;
            } else if (isMedium(FillMode.TPS)) {
                color = PurpurConfig.commandTPSBarTextColorMedium;
            } else {
                color = PurpurConfig.commandTPSBarTextColorLow;
            }
            return MiniMessage.miniMessage().deserialize(color, Placeholder.parsed("text", String.format("%.2f", tps)));
        }

        private Component getMSPTColor() {
            String color;
            if (isGood(FillMode.MSPT)) {
                color = PurpurConfig.commandTPSBarTextColorGood;
            } else if (isMedium(FillMode.MSPT)) {
                color = PurpurConfig.commandTPSBarTextColorMedium;
            } else {
                color = PurpurConfig.commandTPSBarTextColorLow;
            }
            return MiniMessage.miniMessage().deserialize(color, Placeholder.parsed("text", String.format("%.2f", mspt)));
        }

        private Component getPingColor(int ping) {
            String color;
            if (isGood(FillMode.PING, ping)) {
                color = PurpurConfig.commandTPSBarTextColorGood;
            } else if (isMedium(FillMode.PING, ping)) {
                color = PurpurConfig.commandTPSBarTextColorMedium;
            } else {
                color = PurpurConfig.commandTPSBarTextColorLow;
            }
            return MiniMessage.miniMessage().deserialize(color, Placeholder.parsed("text", Integer.toString(ping)));
        }
    }

    public enum FillMode {
        TPS, MSPT, PING
    }
}
