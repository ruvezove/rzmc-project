package org.rzmc.playit.internal;

import gg.playit.Platform;
import gg.playit.PlayitAgent;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.bukkit.Server;

/** Simulated control plane, real loopback Netty forwarding. No account required. */
public final class TransportRegression {
    private static final InetAddress LOCAL = InetAddress.getLoopbackAddress();

    private static final class LocalAgent extends PlayitAgent {
        volatile int port;

        LocalAgent(Platform platform) { super(platform, true); }
        @Override public String getClaimCode() { return null; }

        @Override public void run() throws InterruptedException {
            platform.tunnelConfigured(true);
            platform.controlRegistered();
            var listener = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override protected void initChannel(SocketChannel channel) {
                        platform.newMinecraftConnection(channel.remoteAddress(), channel);
                    }
                }).bind(LOCAL, 0).sync().channel();
            port = ((java.net.InetSocketAddress) listener.localAddress()).getPort();
        }
    }

    private static void until(BooleanSupplier ready) throws Exception {
        long started = System.nanoTime();
        while (!ready.getAsBoolean()) {
            if (System.nanoTime() - started > TimeUnit.SECONDS.toNanos(15)) throw new AssertionError("timeout");
            Thread.sleep(10);
        }
    }

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("playit-test");
        var clock = new AtomicLong();
        var agents = new LinkedBlockingQueue<LocalAgent>();
        try (var sink = new ServerSocket(0, 128, InetAddress.getByName("127.0.0.1"));
             var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            sink.setSoTimeout(15000);
            Server server = (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, values) -> switch (method.getName()) {
                    case "getPort" -> sink.getLocalPort();
                    case "getWorldContainer" -> dir.toFile();
                    case "isStopping" -> false;
                    default -> throw new AssertionError(method.getName());
                });
            var unlinked = ExperimentalPlayitTunnelService.create(server);
            if (!unlinked.start(true, true)) throw new AssertionError("missing key preflight");
            until(() -> "BLOCKED".equals(unlinked.status()));
            if (Files.exists(dir.resolve("playit"))) throw new AssertionError("start triggered enrollment");
            var service = new ExperimentalPlayitTunnelService(server, platform -> {
                var agent = new LocalAgent(platform);
                agents.add(agent);
                return agent;
            }, clock::get);
            if (!service.start(true, true)) throw new AssertionError("start");
            try {
                for (int round = 0; round < 3; round++) {
                    var agent = agents.poll(20, TimeUnit.SECONDS);
                    if (agent == null) throw new AssertionError("reconnect");
                    until(() -> agent.port != 0);
                    var jobs = new ArrayList<Future<?>>();
                    for (int j = 0; j < 32; j++) {
                        jobs.add(pool.submit(() -> {
                            try (var socket = sink.accept()) {
                                socket.setSoTimeout(10000);
                                socket.getInputStream().transferTo(socket.getOutputStream());
                            }
                            return null;
                        }));
                        jobs.add(pool.submit(() -> {
                            try (var client = new Socket(LOCAL, agent.port)) {
                                client.setSoTimeout(10000);
                                byte[] data = new byte[65536];
                                ThreadLocalRandom.current().nextBytes(data);
                                client.getOutputStream().write(data);
                                if (!Arrays.equals(data, client.getInputStream().readNBytes(data.length)))
                                    throw new AssertionError("payload");
                                if (!"FORWARDING".equals(service.status())) throw new AssertionError("status");
                            }
                            return null;
                        }));
                    }
                    for (var job : jobs) job.get(25, TimeUnit.SECONDS);
                    until(() -> service.status().equals("TUNNEL_REGISTERED"));
                    if (!service.transportDetails().endsWith("Local TCP=0")) throw new AssertionError("counter");
                    if (round == 0) clock.addAndGet(TimeUnit.SECONDS.toNanos(31));
                    else agent.platform.notifyError();
                    until(() -> agent.group.isTerminated());
                }
            } finally {
                service.stop();
                until(() -> service.status().equals("STOPPED"));
            }
            if (agents.poll(1500, TimeUnit.MILLISECONDS) != null) throw new AssertionError("restart after stop");
            System.out.println("PASS " + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                + " 96 TCP echoes, heartbeat timeout, error recovery, shutdown");
        } finally {
            Files.delete(dir);
        }
    }
}
