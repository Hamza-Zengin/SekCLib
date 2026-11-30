package com.sekwah.sekclib;

import com.sekwah.sekclib.capabilitysync.CapabilityEntry;
import com.sekwah.sekclib.capabilitysync.CapabilitySyncRegistry;
import com.sekwah.sekclib.capabilitysync.RegisterSyncTrackerTypeEvent;
import com.sekwah.sekclib.capabilitysync.SyncEntry;
import com.sekwah.sekclib.capabilitysync.annotation.Sync;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityBroadcaster;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityInfo;
import com.sekwah.sekclib.capabilitysync.capability.SyncData;
import com.sekwah.sekclib.capabilitysync.capability.SyncDataCapabilityHandler;
import com.sekwah.sekclib.capabilitysync.tracker.CapabilityTracker;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.BaseSyncTrackers;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IntSyncTracker;
import com.sekwah.sekclib.network.SekCPacketHandler;
import com.sekwah.sekclib.network.s2c.ClientCapabilitySyncPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class CapabilityBroadcasterBroadcastTest {

    public static class BroadcastCap {
        public int globalCounter = 1;
        public int privateSecret = 2;
    }

    public static class MixedPlayerCap {
        @Sync
        public int value = 10;
    }

    public static class MixedEntityCap {
        @Sync
        public int value = 20;
    }

    private record SentToPlayer(ServerPlayer player, ClientCapabilitySyncPacket packet) {
    }

    private record SentToEntity(LivingEntity entity, ClientCapabilitySyncPacket packet) {
    }

    private static final Unsafe UNSAFE = getUnsafe();

    @BeforeAll
    static void ensureBaseTrackersRegistered() {
        if (CapabilitySyncRegistry.getTrackerSerializer(int.class) == null) {
            BaseSyncTrackers.registerSyncTrackerEvent(new RegisterSyncTrackerTypeEvent());
        }
    }

    private static Unsafe getUnsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to access Unsafe for test entity allocation", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> clazz) throws InstantiationException {
        return (T) UNSAFE.allocateInstance(clazz);
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static ServerLevel createLevelWithPlayers(List<ServerPlayer> players) throws Exception {
        ServerLevel level = allocate(ServerLevel.class);
        setField(ServerLevel.class, level, "players", players);
        return level;
    }

    private static ServerPlayer createTestServerPlayer(int entityId, ServerLevel level, GameType gameType, Entity cameraTarget) throws Exception {
        ServerPlayer player = allocate(ServerPlayer.class);
        setField(Entity.class, player, "id", entityId);
        setField(Entity.class, player, "level", level);
        ServerPlayerGameMode gameMode = allocate(ServerPlayerGameMode.class);
        setField(ServerPlayerGameMode.class, gameMode, "gameModeForPlayer", gameType);
        setField(ServerPlayer.class, player, "gameMode", gameMode);
        setField(ServerPlayer.class, player, "camera", cameraTarget != null ? cameraTarget : player);
        return player;
    }

    private static LivingEntity createTestMob(int entityId, Level level) throws Exception {
        Pig pig = allocate(Pig.class);
        setField(Entity.class, pig, "id", entityId);
        setField(Entity.class, pig, "level", level);
        return pig;
    }

    private static CapabilityEntry createCapEntry(AttachmentType<BroadcastCap> capType) throws Exception {
        CapabilityEntry capEntry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "broadcast_test_cap"),
                () -> capType,
                BroadcastCap.class
        );
        capEntry.addSyncEntry(new SyncEntry("globalCounter", BroadcastCap.class.getField("globalCounter"), 0, 0, true, new IntSyncTracker()));
        capEntry.addSyncEntry(new SyncEntry("privateSecret", BroadcastCap.class.getField("privateSecret"), 0, 1, false, new IntSyncTracker()));
        return capEntry;
    }

    private static SyncTracker trackerFor(SyncData syncData, String fieldName) {
        for (CapabilityTracker ct : syncData.getCapabilityTrackers()) {
            for (SyncTracker st : ct.getSyncTrackers()) {
                if (st.getSyncEntry().getName().equals(fieldName)) {
                    return st;
                }
            }
        }
        throw new AssertionError("Missing tracker for " + fieldName);
    }

    private static SyncData attachSyncDataWithTrackers(LivingEntity entity, CapabilityEntry capEntry) {
        SyncData syncData = entity.getData(SyncDataCapabilityHandler.SYNC_DATA.get());
        CapabilityTracker ct = new CapabilityTracker(capEntry);
        for (SyncEntry entry : capEntry.getSyncEntries()) {
            ct.addSyncTracker(new SyncTracker(entry));
        }
        syncData.addCapabilityTracker(ct);
        return syncData;
    }

    @Test
    void testPrivateVsGlobalSpectatorRoutingAndDoubleBroadcastSuppression() throws Throwable {
        AttachmentType<SyncData> syncDataType = SyncDataCapabilityHandler.SYNC_DATA.get();
        AttachmentType<BroadcastCap> capType = AttachmentType.builder(BroadcastCap::new).build();
        CapabilityEntry capEntry = createCapEntry(capType);
        List<CapabilityEntry> capabilities = List.of(capEntry);

        List<ServerPlayer> levelPlayers = new ArrayList<>();
        ServerLevel level = createLevelWithPlayers(levelPlayers);
        ServerPlayer target = createTestServerPlayer(101, level, GameType.SURVIVAL, null);
        ServerPlayer spectator = createTestServerPlayer(102, level, GameType.SPECTATOR, target);
        ServerPlayer bystander = createTestServerPlayer(103, level, GameType.SURVIVAL, target);
        levelPlayers.add(target);
        levelPlayers.add(spectator);
        levelPlayers.add(bystander);

        BroadcastCap cap = new BroadcastCap();
        SyncData syncData = attachSyncDataWithTrackers(target, capEntry);

        SyncTracker globalTracker = trackerFor(syncData, "globalCounter");
        SyncTracker privateTracker = trackerFor(syncData, "privateSecret");

        // Initialize baseline as already sent
        globalTracker.markSentValue(cap.globalCounter);
        privateTracker.markSentValue(cap.privateSecret);

        List<SentToPlayer> sentToPlayer = new ArrayList<>();
        List<SentToEntity> sentToTracking = new ArrayList<>();
        List<SentToEntity> sentToTrackingAndSelf = new ArrayList<>();
        AtomicInteger sentToAllCount = new AtomicInteger();

        try {
            SekCPacketHandler.setSender(new SekCPacketHandler.PacketSender() {
                @Override
                public void sendToPlayer(CustomPacketPayload payload, ServerPlayer player) {
                    sentToPlayer.add(new SentToPlayer(player, (ClientCapabilitySyncPacket) payload));
                }

                @Override
                public void sendToAll(CustomPacketPayload payload) {
                    sentToAllCount.incrementAndGet();
                }

                @Override
                public void sendToTracking(CustomPacketPayload payload, LivingEntity entity) {
                    sentToTracking.add(new SentToEntity(entity, (ClientCapabilitySyncPacket) payload));
                }

                @Override
                public void sendToTrackingAndSelf(CustomPacketPayload payload, LivingEntity entity) {
                    sentToTrackingAndSelf.add(new SentToEntity(entity, (ClientCapabilitySyncPacket) payload));
                }
            });

            // 1) Private-only change: routes only to target + spectator, not tracking/trackingAndSelf/bystander
            cap.privateSecret = 77;
            privateTracker.tick(cap);
            assertTrue(privateTracker.isMarkedForSend());

            CapabilityBroadcaster.broadcastCapChanges(target, syncDataType, capabilities, e -> 1, false);
            assertEquals(2, sentToPlayer.size(), "Private delta should route to self and 1 spectator");
            assertSame(target, sentToPlayer.get(0).player());
            assertSame(spectator, sentToPlayer.get(1).player());
            assertTrue(sentToTracking.isEmpty());
            assertTrue(sentToTrackingAndSelf.isEmpty());
            assertEquals(0, sentToAllCount.get());
            assertFalse(privateTracker.isMarkedForSend(), "Delta broadcast must clear markedForSend");

            // Verify double-broadcast in the same tick does NOT re-send the same delta
            CapabilityBroadcaster.broadcastCapChanges(target, syncDataType, capabilities, e -> 1, false);
            assertEquals(2, sentToPlayer.size(), "Second broadcast in same tick must not resend delta");

            // 2) Mixed private + global change: self+spectator get full bundle, tracking gets global-only bundle
            sentToPlayer.clear();
            cap.globalCounter = 55;
            cap.privateSecret = 88;
            globalTracker.tick(cap);
            privateTracker.tick(cap);

            CapabilityBroadcaster.broadcastCapChanges(target, syncDataType, capabilities, e -> 1, false);
            assertEquals(2, sentToPlayer.size());
            assertEquals(1, sentToTracking.size());
            assertTrue(sentToTrackingAndSelf.isEmpty());

            io.netty.buffer.ByteBufAllocator alloc = io.netty.buffer.UnpooledByteBufAllocator.DEFAULT;
            net.minecraft.network.FriendlyByteBuf selfBuf = new net.minecraft.network.FriendlyByteBuf(alloc.buffer());
            ClientCapabilitySyncPacket.encode(sentToPlayer.get(0).packet(), selfBuf);
            ClientCapabilitySyncPacket selfDecoded = ClientCapabilitySyncPacket.decode(selfBuf, id -> id == 1 ? capEntry : null);
            assertEquals(1, selfDecoded.capabilityData.size());
            assertEquals(2, selfDecoded.capabilityData.get(0).changedEntries.size());

            net.minecraft.network.FriendlyByteBuf othersBuf = new net.minecraft.network.FriendlyByteBuf(alloc.buffer());
            ClientCapabilitySyncPacket.encode(sentToTracking.get(0).packet(), othersBuf);
            ClientCapabilitySyncPacket othersDecoded = ClientCapabilitySyncPacket.decode(othersBuf, id -> id == 1 ? capEntry : null);
            assertEquals(1, othersDecoded.capabilityData.size());
            assertEquals(1, othersDecoded.capabilityData.get(0).changedEntries.size(), "Tracking packet must only serialize global entries");
            assertEquals("globalCounter", othersDecoded.capabilityData.get(0).changedEntries.get(0).getSyncEntry().getName());

            assertFalse(globalTracker.isMarkedForSend());
            assertFalse(privateTracker.isMarkedForSend());

            // 3) Global-only change: routes via single sendToTrackingAndSelf packet
            sentToPlayer.clear();
            sentToTracking.clear();
            cap.globalCounter = 99;
            globalTracker.tick(cap);

            CapabilityBroadcaster.broadcastCapChanges(target, syncDataType, capabilities, e -> 1, false);
            assertTrue(sentToPlayer.isEmpty());
            assertTrue(sentToTracking.isEmpty());
            assertEquals(1, sentToTrackingAndSelf.size());
            assertSame(target, sentToTrackingAndSelf.get(0).entity());
            assertFalse(globalTracker.isMarkedForSend());

            // Second call in same tick sends nothing
            CapabilityBroadcaster.broadcastCapChanges(target, syncDataType, capabilities, e -> 1, false);
            assertEquals(1, sentToTrackingAndSelf.size());

            // 4) Non-player LivingEntity global change routes via sendToTrackingAndSelf and suppresses duplicate delta
            sentToTrackingAndSelf.clear();
            LivingEntity mob = createTestMob(201, level);
            BroadcastCap mobCap = new BroadcastCap();
            SyncData mobSyncData = attachSyncDataWithTrackers(mob, capEntry);
            SyncTracker mobGlobal = trackerFor(mobSyncData, "globalCounter");
            mobGlobal.markSentValue(mobCap.globalCounter);
            mobCap.globalCounter = 123;
            mobGlobal.tick(mobCap);

            CapabilityBroadcaster.broadcastCapChanges(mob, syncDataType, capabilities, e -> 1, false);
            assertEquals(1, sentToTrackingAndSelf.size());
            assertSame(mob, sentToTrackingAndSelf.get(0).entity());
            assertFalse(mobGlobal.isMarkedForSend());

            CapabilityBroadcaster.broadcastCapChanges(mob, syncDataType, capabilities, e -> 1, false);
            assertEquals(1, sentToTrackingAndSelf.size());
        } finally {
            SekCPacketHandler.resetSender();
        }
    }

    @Test
    void testEntityVsPlayerCapabilityScopingAndFastPath() throws Exception {
        AttachmentType<MixedPlayerCap> playerCapType = AttachmentType.builder(MixedPlayerCap::new).build();
        AttachmentType<MixedEntityCap> entityCapType = AttachmentType.builder(MixedEntityCap::new).build();

        CapabilityEntry playerCapEntry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "mixed_player_fast_path_cap"),
                () -> playerCapType,
                MixedPlayerCap.class,
                false
        );
        playerCapEntry.addSyncEntry(new SyncEntry("value", MixedPlayerCap.class.getField("value"), 0, 0, true, new IntSyncTracker()));

        CapabilityEntry entityCapEntry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "mixed_entity_fast_path_cap"),
                () -> entityCapType,
                MixedEntityCap.class,
                true
        );
        entityCapEntry.addSyncEntry(new SyncEntry("value", MixedEntityCap.class.getField("value"), 0, 0, true, new IntSyncTracker()));

        List<CapabilityEntry> mixedCaps = List.of(playerCapEntry, entityCapEntry);

        ServerLevel level = createLevelWithPlayers(List.of());
        ServerPlayer player = createTestServerPlayer(301, level, GameType.SURVIVAL, null);
        LivingEntity mob = createTestMob(302, level);

        List<CapabilityEntry> forPlayer = CapabilitySyncRegistry.filterCapabilitiesForEntity(player, mixedCaps);
        List<CapabilityEntry> forMob = CapabilitySyncRegistry.filterCapabilitiesForEntity(mob, mixedCaps);
        assertEquals(List.of(playerCapEntry), forPlayer);
        assertEquals(List.of(entityCapEntry), forMob);
        assertTrue(CapabilitySyncRegistry.filterCapabilitiesForEntity(null, mixedCaps).isEmpty());

        AtomicInteger playerHasDataCalls = new AtomicInteger();
        Map<AttachmentType<?>, Object> playerAttachments = new IdentityHashMap<>();
        playerAttachments.put(playerCapType, new MixedPlayerCap());
        IAttachmentHolder playerHolder = countingHolder(playerAttachments, playerHasDataCalls);

        AtomicInteger mobHasDataCalls = new AtomicInteger();
        Map<AttachmentType<?>, Object> mobAttachments = new IdentityHashMap<>();
        mobAttachments.put(entityCapType, new MixedEntityCap());
        IAttachmentHolder mobHolder = countingHolder(mobAttachments, mobHasDataCalls);

        assertTrue(CapabilityBroadcaster.hasAnySyncedCapability(playerHolder, forPlayer));
        assertFalse(CapabilityBroadcaster.hasAnySyncedCapability(playerHolder, forMob));
        assertTrue(CapabilityBroadcaster.hasAnySyncedCapability(mobHolder, forMob));
        assertFalse(CapabilityBroadcaster.hasAnySyncedCapability(mobHolder, forPlayer));

        SyncData playerSync = new SyncData();
        playerSync.ensureTrackers(playerHolder, forPlayer);
        assertEquals(1, playerSync.getCapabilityTrackers().size());

        SyncData mobSync = new SyncData();
        mobSync.ensureTrackers(mobHolder, forMob);
        assertEquals(1, mobSync.getCapabilityTrackers().size());

        // Steady-state calls must short-circuit without checking hasData again
        playerHasDataCalls.set(0);
        mobHasDataCalls.set(0);
        for (int i = 0; i < 20; i++) {
            playerSync.ensureTrackers(playerHolder, forPlayer);
            mobSync.ensureTrackers(mobHolder, forMob);
        }
        assertEquals(0, playerHasDataCalls.get());
        assertEquals(0, mobHasDataCalls.get());

        // Null-safe direct calls on LivingEntity overloads
        assertDoesNotThrow(() -> playerSync.ensureTrackers((LivingEntity) null));
        assertDoesNotThrow(() -> playerSync.ensureTrackers(player));
        assertDoesNotThrow(() -> mobSync.ensureTrackers(mob));
        assertFalse(CapabilityBroadcaster.hasAnySyncedCapability((LivingEntity) null));
    }

    private static IAttachmentHolder countingHolder(Map<AttachmentType<?>, Object> attachments, AtomicInteger hasDataCalls) {
        return (IAttachmentHolder) Proxy.newProxyInstance(
                IAttachmentHolder.class.getClassLoader(),
                new Class<?>[]{IAttachmentHolder.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("hasData".equals(name) && args != null && args.length == 1) {
                        hasDataCalls.incrementAndGet();
                        return attachments.containsKey(args[0]);
                    }
                    if ("getData".equals(name) && args != null && args.length == 1) {
                        return attachments.get(args[0]);
                    }
                    if ("setData".equals(name) && args != null && args.length == 2) {
                        return attachments.put((AttachmentType<?>) args[0], args[1]);
                    }
                    return null;
                }
        );
    }
}
