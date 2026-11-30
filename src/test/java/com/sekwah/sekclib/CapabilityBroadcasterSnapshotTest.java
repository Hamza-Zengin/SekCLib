package com.sekwah.sekclib;

import com.sekwah.sekclib.capabilitysync.CapabilityEntry;
import com.sekwah.sekclib.capabilitysync.SyncEntry;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityBroadcaster;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityInfo;
import com.sekwah.sekclib.capabilitysync.capability.SyncData;
import com.sekwah.sekclib.capabilitysync.tracker.CapabilityTracker;
import com.sekwah.sekclib.capabilitysync.tracker.ISyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.CompoundTagSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IdentifierSetSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IntSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.StringSetSyncTracker;
import com.sekwah.sekclib.gametest.SekCLibGameTests;
import com.sekwah.sekclib.network.SekCPacketHandler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class CapabilityBroadcasterSnapshotTest {

    public static class SnapshotCapability {
        public int globalCounter = 1;
        public int privateCounter = 2;
        public Set<String> stringSet = new HashSet<>(Set.of("initial"));
        public Set<Identifier> idSet = new HashSet<>(Set.of(Identifier.fromNamespaceAndPath("sekclib", "one")));
        public CompoundTag nbt = new CompoundTag();

        public SnapshotCapability() {
            nbt.putInt("stage", 1);
        }
    }

    private static IAttachmentHolder createInMemoryHolder() {
        Map<AttachmentType<?>, Object> attachments = new IdentityHashMap<>();
        return (IAttachmentHolder) Proxy.newProxyInstance(
                IAttachmentHolder.class.getClassLoader(),
                new Class<?>[]{IAttachmentHolder.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("hasData".equals(name) && args != null && args.length == 1) {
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

    private static CapabilityEntry createCapabilityEntry(AttachmentType<SnapshotCapability> capType) throws Exception {
        CapabilityEntry capEntry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "snapshot_cap"),
                () -> capType,
                SnapshotCapability.class
        );
        capEntry.addSyncEntry(new SyncEntry("globalCounter", SnapshotCapability.class.getField("globalCounter"), 5, 0, true, new IntSyncTracker()));
        capEntry.addSyncEntry(new SyncEntry("privateCounter", SnapshotCapability.class.getField("privateCounter"), 5, 1, false, new IntSyncTracker()));
        capEntry.addSyncEntry(new SyncEntry("stringSet", SnapshotCapability.class.getField("stringSet"), 0, 2, true, new StringSetSyncTracker()));
        capEntry.addSyncEntry(new SyncEntry("idSet", SnapshotCapability.class.getField("idSet"), 0, 3, true, new IdentifierSetSyncTracker()));
        capEntry.addSyncEntry(new SyncEntry("nbt", SnapshotCapability.class.getField("nbt"), 0, 4, true, new CompoundTagSyncTracker()));
        return capEntry;
    }

    @Test
    void testNonMutatingFullCollectDoesNotClearPendingOrMutateTrackerState() throws Throwable {
        AttachmentType<SyncData> syncDataType = AttachmentType.builder(SyncData::new).build();
        AttachmentType<SnapshotCapability> capType = AttachmentType.builder(SnapshotCapability::new).build();
        CapabilityEntry capEntry = createCapabilityEntry(capType);

        IAttachmentHolder holder = createInMemoryHolder();
        SnapshotCapability cap = new SnapshotCapability();
        holder.setData(capType, cap);
        SyncData syncData = new SyncData();
        holder.setData(syncDataType, syncData);
        syncData.ensureTrackers(holder, List.of(capEntry));

        CapabilityTracker ct = syncData.getCapabilityTrackers().get(0);
        SyncTracker globalTracker = ct.getSyncTrackers().get(0);
        SyncTracker privateTracker = ct.getSyncTrackers().get(1);

        // Initial tick marks both trackers for send with baseline values (1, 2) and cooldown = 5
        globalTracker.tick(cap);
        privateTracker.tick(cap);
        assertTrue(globalTracker.isMarkedForSend());
        assertTrue(privateTracker.isMarkedForSend());
        assertEquals(5, globalTracker.getMinTicksLeft());
        assertEquals(5, privateTracker.getMinTicksLeft());

        // Mutate live capability while trackers have pending updates and active cooldowns
        cap.globalCounter = 99;
        cap.privateCounter = 77;
        cap.stringSet.add("spectator_live");

        // Non-mutating full collection (StartTracking / spectator snapshot)
        List<CapabilityInfo> snapshot = CapabilityBroadcaster.collectEntries(
                holder, syncDataType, List.of(capEntry), entry -> 1, true, true, false
        );
        assertEquals(1, snapshot.size());

        // Collected snapshot should reflect live values without mutating shared trackers
        assertEquals(4, snapshot.get(0).changedEntries.size());
        assertEquals(1, snapshot.get(0).changedPrivateEntries.size());
        assertEquals(99, snapshot.get(0).changedEntries.get(0).getSendValue());
        assertEquals(77, snapshot.get(0).changedPrivateEntries.get(0).getSendValue());

        // Pending dirty flags, previous sendValue, and cooldowns must remain untouched
        assertTrue(globalTracker.isMarkedForSend(), "mutateTrackers=false must not clear markedForSend");
        assertTrue(privateTracker.isMarkedForSend(), "mutateTrackers=false must not clear private markedForSend");
        assertEquals(1, globalTracker.getSendValue(), "mutateTrackers=false must not overwrite tracker sendValue");
        assertEquals(2, privateTracker.getSendValue(), "mutateTrackers=false must not overwrite private tracker sendValue");
        assertEquals(5, globalTracker.getMinTicksLeft(), "mutateTrackers=false must not mutate cooldown");
        assertEquals(5, privateTracker.getMinTicksLeft(), "mutateTrackers=false must not mutate private cooldown");

        // Mutating live capability after snapshot must not mutate already-captured snapshot set
        cap.stringSet.add("mutated_after_snapshot");
        ISyncTrackerData setSnapshot = snapshot.get(0).changedEntries.get(1);
        assertEquals(Set.of("initial", "spectator_live"), setSnapshot.getSendValue());

        // Mutating collect (login/respawn) DOES mark sent values and clear pending flags
        List<CapabilityInfo> mutating = CapabilityBroadcaster.collectEntries(
                holder, syncDataType, List.of(capEntry), entry -> 1, true, true, true
        );
        assertEquals(1, mutating.size());
        assertFalse(globalTracker.isMarkedForSend());
        assertFalse(privateTracker.isMarkedForSend());
        assertEquals(99, globalTracker.getSendValue());
        assertEquals(77, privateTracker.getSendValue());
    }

    @Test
    void testDeltaCollectProducesIsolatedSyncTrackerDataSnapshots() throws Throwable {
        AttachmentType<SyncData> syncDataType = AttachmentType.builder(SyncData::new).build();
        AttachmentType<SnapshotCapability> capType = AttachmentType.builder(SnapshotCapability::new).build();
        CapabilityEntry capEntry = createCapabilityEntry(capType);

        IAttachmentHolder holder = createInMemoryHolder();
        SnapshotCapability cap = new SnapshotCapability();
        holder.setData(capType, cap);
        SyncData syncData = new SyncData();
        holder.setData(syncDataType, syncData);
        syncData.ensureTrackers(holder, List.of(capEntry));

        CapabilityTracker ct = syncData.getCapabilityTrackers().get(0);
        for (SyncTracker tracker : ct.getSyncTrackers()) {
            tracker.tick(cap);
        }

        // Delta collection (returnAll = false)
        List<CapabilityInfo> delta = CapabilityBroadcaster.collectEntries(
                holder, syncDataType, List.of(capEntry), entry -> 1, false, true, false
        );
        assertEquals(1, delta.size());
        CapabilityInfo info = delta.get(0);
        assertEquals(4, info.changedEntries.size());
        assertEquals(1, info.changedPrivateEntries.size());

        // No live SyncTracker references may be placed into CapabilityInfo
        for (ISyncTrackerData entry : info.changedEntries) {
            assertInstanceOf(SyncTrackerData.class, entry);
            assertFalse(entry instanceof SyncTracker, "Delta CapabilityInfo must not hold live SyncTracker references");
        }
        for (ISyncTrackerData entry : info.changedPrivateEntries) {
            assertInstanceOf(SyncTrackerData.class, entry);
            assertFalse(entry instanceof SyncTracker, "Delta CapabilityInfo must not hold live SyncTracker references");
        }

        // Mutate the live capability AND live trackers after delta collection
        cap.globalCounter = 555;
        cap.stringSet.add("after_delta");
        cap.idSet.add(Identifier.fromNamespaceAndPath("sekclib", "two"));
        cap.nbt.putInt("stage", 99);
        for (SyncTracker tracker : ct.getSyncTrackers()) {
            tracker.markSentValue(tracker.getSyncEntry().getValue(cap));
        }

        // Captured snapshots must remain isolated from live tracker and capability mutations
        assertEquals(1, info.changedEntries.get(0).getSendValue());
        assertEquals(Set.of("initial"), info.changedEntries.get(1).getSendValue());
        assertEquals(Set.of(Identifier.fromNamespaceAndPath("sekclib", "one")), info.changedEntries.get(2).getSendValue());
        CompoundTag nbtSnapshot = (CompoundTag) info.changedEntries.get(3).getSendValue();
        assertEquals(1, nbtSnapshot.getIntOr("stage", 0));

        assertTrue(CapabilityBroadcaster.collectEntries(null, true, true, false).isEmpty());
    }

    @Test
    void testGameTestNamespaceCheckAndPacketSenderHook() {
        String previousEnable = System.getProperty("neoforge.enableGameTest");
        String previousNamespaces = System.getProperty("neoforge.enabledGameTestNamespaces");
        try {
            System.clearProperty("neoforge.enableGameTest");
            System.setProperty("neoforge.enabledGameTestNamespaces", "");
            assertFalse(SekCLibGameTests.isGameTestEnabled());

            System.setProperty("neoforge.enabledGameTestNamespaces", "othermod,another");
            assertFalse(SekCLibGameTests.isGameTestEnabled());

            System.setProperty("neoforge.enabledGameTestNamespaces", "othermod, sekclib ");
            assertTrue(SekCLibGameTests.isGameTestEnabled());
        } finally {
            if (previousEnable == null) System.clearProperty("neoforge.enableGameTest");
            else System.setProperty("neoforge.enableGameTest", previousEnable);
            if (previousNamespaces == null) System.clearProperty("neoforge.enabledGameTestNamespaces");
            else System.setProperty("neoforge.enabledGameTestNamespaces", previousNamespaces);
        }

        AtomicInteger calls = new AtomicInteger();
        try {
            SekCPacketHandler.setSender(new SekCPacketHandler.PacketSender() {
                @Override
                public void sendToPlayer(CustomPacketPayload payload, ServerPlayer player) {
                    calls.incrementAndGet();
                }

                @Override
                public void sendToAll(CustomPacketPayload payload) {
                    calls.incrementAndGet();
                }

                @Override
                public void sendToTracking(CustomPacketPayload payload, LivingEntity entity) {
                    calls.incrementAndGet();
                }

                @Override
                public void sendToTrackingAndSelf(CustomPacketPayload payload, LivingEntity entity) {
                    calls.incrementAndGet();
                }
            });
            SekCPacketHandler.sendToAll(null);
            SekCPacketHandler.sendToPlayer(null, null);
            SekCPacketHandler.sendToTracking(null, null);
            SekCPacketHandler.sendToTrackingAndSelf(null, null);
            assertEquals(4, calls.get());
        } finally {
            SekCPacketHandler.resetSender();
        }
    }
}
