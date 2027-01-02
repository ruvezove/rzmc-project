package gg.playit;

import gg.playit.proto.rest.AgentTunnel;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.util.ReferenceCountUtil;
import org.slf4j.Logger;

import java.net.InetSocketAddress;

public class ForwardingSocketCompatLayer implements SocketCompatLayer {
    private final String id;
    private final InetSocketAddress targetAddress;
    private final PlayitAgent agent;
    private final Runnable onLocalConnected;
    private final Runnable onDisconnected;

    public ForwardingSocketCompatLayer(String id, InetSocketAddress targetAddress, PlayitAgent agent) {
        this(id, targetAddress, agent, () -> {});
    }

    public ForwardingSocketCompatLayer(String id, InetSocketAddress targetAddress, PlayitAgent agent,
                                      Runnable onLocalConnected) {
        this(id, targetAddress, agent, onLocalConnected, () -> {});
    }

    public ForwardingSocketCompatLayer(String id, InetSocketAddress targetAddress, PlayitAgent agent,
                                      Runnable onLocalConnected, Runnable onDisconnected) {
        this.onDisconnected = java.util.Objects.requireNonNull(onDisconnected);
        this.onLocalConnected = java.util.Objects.requireNonNull(onLocalConnected);
        this.id = id;
        this.targetAddress = targetAddress;
        this.agent = agent;
    }

    @Override
    public void receivedConnection(InetSocketAddress localAddress, InetSocketAddress remoteAddress, SocketChannel channel) {
        channel.config().setAutoRead(false);
        channel.pipeline().addLast(new PlayitBoundHandler());
    }

    @Override
    public String protocolName() {
        return id;
    }

    @Override
    public void tunnelUpdated(AgentTunnel tunnel) {
    }

    // RZMC - transfer ownership once, and stop the pair if a write cannot complete.
    static void forwardRead(ChannelHandlerContext ctx, Channel peer, Object msg, Logger logger) {
        if (peer == null || !peer.isActive()) {
            ReferenceCountUtil.release(msg);
            ctx.close();
            if (peer != null) peer.close();
            return;
        }
        peer.writeAndFlush(msg).addListener(result -> {
            if (result.isSuccess()) {
                if (ctx.channel().isActive()) ctx.read();
            } else {
                logger.error("Error forwarding TCP data", result.cause());
                ctx.close();
                peer.close();
            }
        });
    }

    private static void closePeer(Channel peer) {
        if (peer == null) return;
        if (peer.isActive()) {
            peer.writeAndFlush(Unpooled.EMPTY_BUFFER).addListener(ChannelFutureListener.CLOSE);
        } else {
            peer.close();
        }
    }

    private class LocalBoundHandler extends ChannelInboundHandlerAdapter {
        SocketChannel toPlayit;
        public LocalBoundHandler(SocketChannel channel) {
            super();
            toPlayit = channel;
        }

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            ctx.read();
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            forwardRead(ctx, toPlayit, msg, agent.logger);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            closePeer(toPlayit);
            ctx.fireChannelInactive();
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
            agent.logger.error("Error on LocalBoundHandler", cause);
            ctx.close();
            toPlayit.close();
        }
    }

    private class PlayitBoundHandler extends ChannelInboundHandlerAdapter {
        SocketChannel toLocal;

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            if (toLocal != null) return;
            var fut = new Bootstrap()
                    .group(agent.group)
                    .channel(agent.epoll ? EpollSocketChannel.class : NioSocketChannel.class)
                .option(ChannelOption.TCP_NODELAY, true)
                .option(ChannelOption.SO_KEEPALIVE, true)
                    .handler(new LocalBoundHandler((SocketChannel) ctx.channel()))
                    .option(ChannelOption.AUTO_READ, false)
                    .connect(targetAddress);
            toLocal = (SocketChannel) fut.channel();
            fut.addListener(it -> {
                if (it.isSuccess()) {
                    if (ctx.channel().isActive()) {
                        onLocalConnected.run();
                        fut.channel().closeFuture().addListener(closed -> onDisconnected.run());
                        ctx.read();
                    } else fut.channel().close();
                } else {
                    agent.logger.error("Error opening localbound channel", it.cause());
                    ctx.close();
                    fut.channel().close();
                }
            });
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object msg) {
            forwardRead(ctx, toLocal, msg, agent.logger);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            closePeer(toLocal);
            ctx.fireChannelInactive();
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) throws Exception {
            agent.logger.error("Error on PlayitBoundHandler", cause);
            ctx.close();
            if (toLocal != null) toLocal.close();
        }
    }
}