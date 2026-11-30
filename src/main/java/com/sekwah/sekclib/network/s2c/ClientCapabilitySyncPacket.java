package com.sekwah.sekclib.network.s2c;

import com.sekwah.sekclib.SekCLib;
import com.sekwah.sekclib.capabilitysync.CapabilityEntry;
import com.sekwah.sekclib.capabilitysync.SyncEntry;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityInfo;
import com.sekwah.sekclib.capabilitysync.tracker.ISyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerData;
import com.sekwah.sekclib.registries.SekCLibRegistries;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Structure
 * int what player it targets
 * int how many capabilities
 * <p>
 * int capability sync id
 * int how many fields to sync
 * <p>
 * int id for which field on the capability to sync. (this stops types needing to by synced with a registry)
 * boolean has data (not null) (if its null skip encoding & decoding)
 * (push to the tracker to handle the encoding and decoding)
 */
public class ClientCapabilitySyncPacket implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ClientCapabilitySyncPacket> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(SekCLib.MOD_ID, "client_capability_sync"));

    public static final StreamCodec<FriendlyByteBuf, ClientCapabilitySyncPacket> STREAM_CODEC =
            StreamCodec.ofMember(ClientCapabilitySyncPacket::encode, ClientCapabilitySyncPacket::decode);

    public static final int MAX_SYNC_ENTRIES = 256;

    private final int entityId;
    public List<CapabilityInfo> capabilityData;
    private boolean includePrivate;

    /**
     * To construct the data for serialisation
     *
     * @param entity
     * @param capabilityData
     * @param includePrivate - should include non global tags
     */
    public ClientCapabilitySyncPacket(LivingEntity entity, List<CapabilityInfo> capabilityData, boolean includePrivate) {
        this(entity.getId(), capabilityData, includePrivate);
    }

    public ClientCapabilitySyncPacket(int entityId, List<CapabilityInfo> capabilityData, boolean includePrivate) {
        this.entityId = entityId;
        this.capabilityData = new ArrayList<>(capabilityData);
        this.includePrivate = includePrivate;
        if (!includePrivate) {
            this.capabilityData.removeIf(data -> data.changedEntries.isEmpty());
        }
    }

    private ClientCapabilitySyncPacket(int player, List<CapabilityInfo> capabilityData) {
        this.entityId = player;
        this.capabilityData = capabilityData;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public int getEntityId() {
        return entityId;
    }

    public static void encodeSyncTrackers(List<ISyncTrackerData> trackers, FriendlyByteBuf outBuffer) {
        if (trackers.size() > MAX_SYNC_ENTRIES) {
            throw new IllegalArgumentException("Sync tracker count " + trackers.size() + " exceeds max " + MAX_SYNC_ENTRIES);
        }
        for (ISyncTrackerData tracker : trackers) {
            int trackerId = tracker.getSyncEntry().getTrackerId();
            if (trackerId < 0 || trackerId >= MAX_SYNC_ENTRIES) {
                throw new IllegalArgumentException("Tracker id " + trackerId + " out of valid range 0..255");
            }
            outBuffer.writeByte(trackerId);
            Object sendValue = tracker.getSendValue();
            outBuffer.writeBoolean(sendValue != null);
            if (sendValue != null) {
                tracker.getSyncEntry().getSerializer().encode(sendValue, outBuffer);
            }
        }
    }

    /**
     * @param capability for context on how to de-code the capabilities
     * @param inBuffer
     * @return
     */
    public static List<ISyncTrackerData> decodeSyncTrackers(CapabilityEntry capability, FriendlyByteBuf inBuffer) {
        if (inBuffer.readableBytes() < 4) {
            SekCLib.LOGGER.warn("Received truncated sync tracker header ({} bytes)", inBuffer.readableBytes());
            inBuffer.skipBytes(inBuffer.readableBytes());
            return Collections.emptyList();
        }
        int trackerCount = inBuffer.readInt();
        if (trackerCount < 0 || trackerCount > MAX_SYNC_ENTRIES) {
            SekCLib.LOGGER.warn("Received invalid tracker count: {}", trackerCount);
            inBuffer.skipBytes(inBuffer.readableBytes());
            return Collections.emptyList();
        }
        List<ISyncTrackerData> syncTrackerDataList = new ArrayList<>(trackerCount);
        for (int i = 0; i < trackerCount; i++) {
            if (inBuffer.readableBytes() < 2) {
                SekCLib.LOGGER.warn("Received truncated sync tracker entry ({} bytes remaining)", inBuffer.readableBytes());
                inBuffer.skipBytes(inBuffer.readableBytes());
                return Collections.emptyList();
            }
            int trackerId = inBuffer.readUnsignedByte();
            boolean hasData = inBuffer.readBoolean();
            if (capability == null || trackerId < 0 || trackerId >= capability.getSyncEntries().size()) {
                SekCLib.LOGGER.warn("Invalid tracker id: {} for capability", trackerId);
                inBuffer.skipBytes(inBuffer.readableBytes());
                return Collections.emptyList();
            }
            SyncEntry tracker = capability.getSyncEntries().get(trackerId);
            Object data = null;
            if (hasData) {
                try {
                    data = tracker.getSerializer().decode(inBuffer);
                } catch (IndexOutOfBoundsException | IllegalArgumentException | DecoderException e) {
                    SekCLib.LOGGER.warn("Failed to decode sync tracker {} payload: {}", trackerId, e.getMessage());
                    inBuffer.skipBytes(inBuffer.readableBytes());
                    return Collections.emptyList();
                }
            }
            syncTrackerDataList.add(new SyncTrackerData(tracker, data));
        }
        return syncTrackerDataList;
    }

    public static void encode(ClientCapabilitySyncPacket msg, FriendlyByteBuf outBuffer) {
        if (msg.capabilityData.size() > MAX_SYNC_ENTRIES) {
            throw new IllegalArgumentException("Capability count " + msg.capabilityData.size() + " exceeds max " + MAX_SYNC_ENTRIES);
        }
        outBuffer.writeInt(msg.entityId);
        outBuffer.writeInt(msg.capabilityData.size());
        for (CapabilityInfo capInfo : msg.capabilityData) {
            outBuffer.writeInt(capInfo.capabilityId);
            int count = capInfo.changedEntries.size();
            if (msg.includePrivate) count += capInfo.changedPrivateEntries.size();
            if (count > MAX_SYNC_ENTRIES) {
                throw new IllegalArgumentException("Sync tracker count " + count + " exceeds max " + MAX_SYNC_ENTRIES);
            }
            outBuffer.writeInt(count);

            encodeSyncTrackers(capInfo.changedEntries, outBuffer);
            if (msg.includePrivate) encodeSyncTrackers(capInfo.changedPrivateEntries, outBuffer);
        }
    }

    public static ClientCapabilitySyncPacket decode(FriendlyByteBuf inBuffer) {
        return decode(inBuffer, SekCLibRegistries.CAPABILITY_REGISTRY::byId);
    }

    public static ClientCapabilitySyncPacket decode(FriendlyByteBuf inBuffer, java.util.function.IntFunction<CapabilityEntry> capabilityLookup) {
        if (inBuffer.readableBytes() < 8) {
            SekCLib.LOGGER.warn("Received truncated capability sync packet header ({} bytes)", inBuffer.readableBytes());
            inBuffer.skipBytes(inBuffer.readableBytes());
            return new ClientCapabilitySyncPacket(-1, Collections.emptyList());
        }
        int playerId = inBuffer.readInt();
        int capCount = inBuffer.readInt();
        if (capCount < 0 || capCount > MAX_SYNC_ENTRIES) {
            SekCLib.LOGGER.warn("Received invalid capability count: {}", capCount);
            inBuffer.skipBytes(inBuffer.readableBytes());
            return new ClientCapabilitySyncPacket(playerId, Collections.emptyList());
        }
        List<CapabilityInfo> capabilityInfoList = new ArrayList<>(capCount);
        for (int i = 0; i < capCount; i++) {
            if (inBuffer.readableBytes() < 4) {
                SekCLib.LOGGER.warn("Received truncated capability entry ({} bytes remaining)", inBuffer.readableBytes());
                inBuffer.skipBytes(inBuffer.readableBytes());
                break;
            }
            int capId = inBuffer.readInt();
            CapabilityEntry capability = capabilityLookup != null ? capabilityLookup.apply(capId) : null;
            if (capability == null) {
                SekCLib.LOGGER.warn("Received capability sync packet for unregistered capability id: {}", capId);
                inBuffer.skipBytes(inBuffer.readableBytes());
                break;
            }
            List<ISyncTrackerData> syncTrackers = decodeSyncTrackers(capability, inBuffer);
            if (!syncTrackers.isEmpty()) {
                CapabilityInfo capInfo = new CapabilityInfo(capId, capability);
                capInfo.changedEntries.addAll(syncTrackers);
                capabilityInfoList.add(capInfo);
            }
        }

        return new ClientCapabilitySyncPacket(playerId, capabilityInfoList);
    }
}
