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
package com.viaversion.bungee;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import java.lang.reflect.Method;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.protocol.MinecraftEncoder;
import net.md_5.bungee.protocol.Protocol;

final class PlayerDetailsSender extends ChannelOutboundHandlerAdapter {

    private final Server server;
    private final ProxiedPlayer player;
    private final String channel;
    private final byte[] message;
    private boolean checkScheduled;

    private PlayerDetailsSender(final Server server, final ProxiedPlayer player, final String channel, final byte[] message) {
        this.server = server;
        this.player = player;
        this.channel = channel;
        this.message = message;
    }

    static void sendWhenReady(final Server server, final ProxiedPlayer player, final String channel, final byte[] message) {
        final Channel backend = BackendChannel.get(server);
        if (backend.isActive()) {
            backend.pipeline().addLast(new PlayerDetailsSender(server, player, channel, message));
        }
    }

    @Override
    public void handlerAdded(final ChannelHandlerContext ctx) {
        checkAfterWrite(ctx);
    }

    @Override
    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
        ctx.write(msg, promise);
        checkAfterWrite(ctx);
    }

    private void checkAfterWrite(final ChannelHandlerContext ctx) {
        if (checkScheduled) {
            return;
        }

        // Bungee may finish switching either the encoder or the player's server after this write.
        checkScheduled = true;
        ctx.executor().execute(() -> {
            checkScheduled = false;
            if (ctx.isRemoved()) {
                return;
            }

            if (!ctx.channel().isActive() || !server.isConnected() || player.getServer() != server) {
                ctx.pipeline().remove(this);
                return;
            }

            if (ctx.pipeline().get(MinecraftEncoder.class).getProtocol() == Protocol.GAME) {
                ctx.pipeline().remove(this);
                server.sendData(channel, message);
            }
        });
    }

    // Bungee's public Server API does not expose the backend channel.
    private static final class BackendChannel {
        private static final Method GET_WRAPPER;
        private static final Method GET_CHANNEL;

        static {
            try {
                GET_WRAPPER = Class.forName("net.md_5.bungee.ServerConnection").getMethod("getCh");
                GET_CHANNEL = GET_WRAPPER.getReturnType().getMethod("getHandle");
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Could not find BungeeCord's backend channel accessor", e);
            }
        }

        private static Channel get(final Server server) {
            try {
                return (Channel) GET_CHANNEL.invoke(GET_WRAPPER.invoke(server));
            } catch (final ReflectiveOperationException e) {
                throw new IllegalStateException("Could not access BungeeCord's backend channel", e);
            }
        }
    }
}
