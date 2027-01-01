package org.purpurmc.purpur.network;

import java.io.IOException;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;

/**
 * Optional native protocol integrity check, independent of combat/movement
 * prediction. Works on decoded immutable data before listener dispatch.
 * Never reads player state or changes velocity, position, or plugin sanctions.
 */
public final class NativeBadPackets {
    private NativeBadPackets() {}

    public static void validate(PacketFlow expected, Packet<?> packet, PacketType<?> type)
            throws IOException {
        if (expected != PacketFlow.SERVERBOUND) return;
        if (type == null || !sameDirection(expected, type.flow())) {
            throw new IOException("RZMC: invalid inbound packet direction");
        }

        if (packet instanceof ServerboundMovePlayerPacket movement) {
            if (!finiteMotion(movement.getX(0), movement.getY(0), movement.getZ(0),
                movement.getYRot(0), movement.getXRot(0))) {
                throw new IOException("RZMC: invalid inbound movement data");
            }
        } else if (packet instanceof ServerboundMoveVehiclePacket movement) {
            var pose = movement.movingTo();
            var position = pose.position();
            if (!finiteMotion(position.x(), position.y(), position.z(), pose.yRot(), pose.xRot())) {
                throw new IOException("RZMC: invalid inbound movement data");
            }
        }
    }

    static boolean sameDirection(PacketFlow expected, PacketFlow actual) {
        return expected != null && expected == actual;
    }

    static boolean finiteMotion(double x, double y, double z, float yaw, float pitch) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
            && Float.isFinite(yaw) && Float.isFinite(pitch);
    }
}
