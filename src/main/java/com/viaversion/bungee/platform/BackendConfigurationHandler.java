/*
 * This file is part of ViaBungee - https://github.com/ViaVersion/ViaBungee
 * Copyright (C) 2016-2027 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.bungee.platform;

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.protocols.v1_20to1_20_2.Protocol1_20To1_20_2;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.PendingWriteQueue;
import java.nio.channels.ClosedChannelException;
import net.md_5.bungee.protocol.MinecraftEncoder;
import net.md_5.bungee.protocol.Protocol;
import net.md_5.bungee.protocol.packet.FinishConfiguration;

final class BackendConfigurationHandler extends ChannelDuplexHandler {

    private final UserConnection connection;
    private PendingWriteQueue pendingWrites;
    private boolean flushPending;

    BackendConfigurationHandler(final UserConnection connection) {
        this.connection = connection;
    }

    @Override
    public void handlerAdded(final ChannelHandlerContext ctx) {
        pendingWrites = new PendingWriteQueue(ctx);
    }

    @Override
    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
        if (!pendingWrites.isEmpty()) {
            pendingWrites.add(msg, promise);
            return;
        }

        if (!isFinishConfiguration(ctx, msg)) {
            ctx.write(msg, promise);
            return;
        }

        // ChannelWrapper switches the encoder to GAME after writeAndFlush returns. Via can
        // replay the join and cause reentrant Bungee writes as soon as it sees this packet.
        pendingWrites.add(msg, promise);
        ctx.executor().execute(() -> {
            if (pendingWrites.isEmpty()) {
                return;
            }

            final boolean flush = flushPending;
            flushPending = false;
            pendingWrites.removeAndWriteAll();
            if (flush) {
                ctx.flush();
            }
        });
    }

    @Override
    public void flush(final ChannelHandlerContext ctx) {
        if (pendingWrites.isEmpty()) {
            ctx.flush();
        } else {
            flushPending = true;
        }
    }

    @Override
    public void channelInactive(final ChannelHandlerContext ctx) {
        pendingWrites.removeAndFailAll(new ClosedChannelException());
        ctx.fireChannelInactive();
    }

    @Override
    public void handlerRemoved(final ChannelHandlerContext ctx) {
        pendingWrites.removeAndFailAll(new ClosedChannelException());
    }

    private boolean isFinishConfiguration(final ChannelHandlerContext ctx, final Object msg) {
        // Both Bungee's encoded packet and its forwarded PacketWrapper reach this handler as bytes.
        if (!(msg instanceof ByteBuf buf) || buf.readableBytes() != 1
            || !connection.getProtocolInfo().getPipeline().contains(Protocol1_20To1_20_2.class)) {
            return false;
        }

        final MinecraftEncoder encoder = ctx.pipeline().get(MinecraftEncoder.class);
        final int id = buf.getUnsignedByte(buf.readerIndex());
        return encoder.getProtocol() == Protocol.CONFIGURATION && id < 0x80
            && Protocol.CONFIGURATION.TO_SERVER.createPacket(id, encoder.getProtocolVersion()) instanceof FinishConfiguration;
    }
}
