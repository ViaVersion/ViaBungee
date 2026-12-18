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
package com.viaversion.bungee.providers;

import com.viaversion.bungee.platform.BungeeViaInjector;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ConnectionOptionsProvider;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelPipeline;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Enables compression on BungeeCord's backend connections to 26.4+ servers.
 */
public final class BungeeConnectionOptionsProvider implements ConnectionOptionsProvider {

    private static final String BOSS_HANDLER = "inbound-boss";
    private static final MethodHandle GET_CHANNEL_WRAPPER;
    private static final MethodHandle SET_COMPRESSION_THRESHOLD;

    static {
        try {
            final MethodHandles.Lookup lookup = MethodHandles.lookup();
            final Class<?> handlerBossClass = Class.forName("net.md_5.bungee.netty.HandlerBoss");
            final Class<?> channelWrapperClass = Class.forName("net.md_5.bungee.netty.ChannelWrapper");

            GET_CHANNEL_WRAPPER = MethodHandles.privateLookupIn(handlerBossClass, lookup).findGetter(handlerBossClass, "channel", channelWrapperClass);
            SET_COMPRESSION_THRESHOLD = lookup.findVirtual(channelWrapperClass, "setCompressionThreshold", MethodType.methodType(void.class, int.class));
        } catch (final ReflectiveOperationException e) {
            Via.getPlatform().getLogger().severe("Error initializing BungeeConnectionOptionsProvider, try updating BungeeCord or ViaVersion!");
            throw new RuntimeException(e);
        }
    }

    @Override
    public void applyOutbound(final UserConnection connection, final byte options, final int compressionThreshold) {
        if ((options & COMPRESSION) == 0) {
            return;
        }

        // Enables both directions at once, which is fine since the server waits for the acknowledgement before sending anything else
        final Channel channel = connection.getChannel();
        try {
            SET_COMPRESSION_THRESHOLD.invoke(GET_CHANNEL_WRAPPER.invoke(channel.pipeline().get(BOSS_HANDLER)), compressionThreshold);
        } catch (final Throwable e) {
            throw new IllegalStateException("Failed to enable compression", e);
        }

        // Bungee adds the decompressor behind our decoder, and no SetCompression packet triggers the reorder; we may be mid-decode, so defer it
        channel.eventLoop().execute(() -> {
            final ChannelPipeline pipeline = channel.pipeline();
            final String decoderName = Via.getManager().getInjector().getDecoderName();
            final ChannelHandler decoder = pipeline.remove(decoderName);
            pipeline.addBefore(BungeeViaInjector.PACKET_DECODER, decoderName, decoder);
        });
    }
}
