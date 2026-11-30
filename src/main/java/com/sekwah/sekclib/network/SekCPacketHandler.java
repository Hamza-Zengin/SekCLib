package com.sekwah.sekclib.network;

import com.sekwah.sekclib.SekCLib;
import com.sekwah.sekclib.network.s2c.ClientCapabilitySyncPacket;
import com.sekwah.sekclib.network.s2c.ClientVelocityPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = SekCLib.MOD_ID)
public class SekCPacketHandler {

    public static final String PROTOCOL_VERSION = "1";

    @SubscribeEvent
    public static void registerPayloads(final RegisterPayloadHandlersEvent event) {
        final PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToClient(ClientCapabilitySyncPacket.TYPE, ClientCapabilitySyncPacket.STREAM_CODEC);
        registrar.playToClient(ClientVelocityPacket.TYPE, ClientVelocityPacket.STREAM_CODEC);
    }

    public interface PacketSender {
        void sendToPlayer(CustomPacketPayload payload, ServerPlayer player);

        void sendToAll(CustomPacketPayload payload);

        void sendToTracking(CustomPacketPayload payload, LivingEntity entity);

        void sendToTrackingAndSelf(CustomPacketPayload payload, LivingEntity entity);
    }

    public static final PacketSender DEFAULT_SENDER = new PacketSender() {
        @Override
        public void sendToPlayer(CustomPacketPayload payload, ServerPlayer player) {
            if (player.connection != null && player.connection.hasChannel(payload)) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }

        @Override
        public void sendToAll(CustomPacketPayload payload) {
            PacketDistributor.sendToAllPlayers(payload);
        }

        @Override
        public void sendToTracking(CustomPacketPayload payload, LivingEntity entity) {
            PacketDistributor.sendToPlayersTrackingEntity(entity, payload);
        }

        @Override
        public void sendToTrackingAndSelf(CustomPacketPayload payload, LivingEntity entity) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(entity, payload);
        }
    };

    private static volatile PacketSender sender = DEFAULT_SENDER;

    public static void setSender(PacketSender packetSender) {
        sender = packetSender != null ? packetSender : DEFAULT_SENDER;
    }

    public static void resetSender() {
        sender = DEFAULT_SENDER;
    }

    public static void sendToPlayer(CustomPacketPayload payload, ServerPlayer player) {
        sender.sendToPlayer(payload, player);
    }

    public static void sendToAll(CustomPacketPayload payload) {
        sender.sendToAll(payload);
    }

    public static void sendToTracking(CustomPacketPayload payload, LivingEntity entity) {
        sender.sendToTracking(payload, entity);
    }

    public static void sendToTrackingAndSelf(CustomPacketPayload payload, LivingEntity entity) {
        sender.sendToTrackingAndSelf(payload, entity);
    }
}
