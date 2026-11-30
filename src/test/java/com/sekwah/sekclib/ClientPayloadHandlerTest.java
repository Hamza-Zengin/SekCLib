package com.sekwah.sekclib;

import com.sekwah.sekclib.capabilitysync.CapabilityEntry;
import com.sekwah.sekclib.capabilitysync.SyncEntry;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityInfo;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerUpdater;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IntSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.StringSetSyncTracker;
import com.sekwah.sekclib.network.s2c.ClientCapabilitySyncPacket;
import com.sekwah.sekclib.network.s2c.ClientPayloadHandler;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ClientPayloadHandlerTest {

    public static class ClientCap {
        public int counter = 10;
        public int deltaAccum = 5;
        public Set<String> tags = new HashSet<>(Set.of("existing"));
    }

    private static class DeltaAccumTracker implements SyncTrackerSerializer<Integer>, SyncTrackerUpdater<Integer> {
        @Override
        public void encode(Integer objectToSend, FriendlyByteBuf outBuffer) {
            outBuffer.writeInt(objectToSend);
        }

        @Override
        public Integer decode(FriendlyByteBuf inBuffer) {
            return inBuffer.readInt();
        }

        @Override
        public Integer updateTracker(Integer newData, Integer oldData) {
            return (oldData != null ? oldData : 0) + (newData != null ? newData : 0);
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

    private static CapabilityEntry createCapEntry(AttachmentType<ClientCap> capType) throws Exception {
        CapabilityEntry entry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "client_payload_test_cap"),
                () -> capType,
                ClientCap.class
        );
        entry.addSyncEntry(new SyncEntry("counter", ClientCap.class.getField("counter"), 0, 0, true, new IntSyncTracker()));
        entry.addSyncEntry(new SyncEntry("deltaAccum", ClientCap.class.getField("deltaAccum"), 0, 1, true, new DeltaAccumTracker()));
        entry.addSyncEntry(new SyncEntry("tags", ClientCap.class.getField("tags"), 0, 2, true, new StringSetSyncTracker()));
        return entry;
    }

    @Test
    void testApplyCapabilitySyncSetsValuesAndDispatchesSyncTrackerUpdater() throws Exception {
        AttachmentType<ClientCap> capType = AttachmentType.builder(ClientCap::new).build();
        CapabilityEntry capEntry = createCapEntry(capType);
        IAttachmentHolder holder = createInMemoryHolder();
        ClientCap cap = new ClientCap();
        holder.setData(capType, cap);

        CapabilityInfo capInfo = new CapabilityInfo(3, capEntry);
        capInfo.changedEntries.add(new SyncTrackerData(capEntry.getSyncEntries().get(0), 42));
        capInfo.changedEntries.add(new SyncTrackerData(capEntry.getSyncEntries().get(1), 7));
        capInfo.changedEntries.add(new SyncTrackerData(capEntry.getSyncEntries().get(2), new HashSet<>(Set.of("updated"))));

        ClientCapabilitySyncPacket outbound = new ClientCapabilitySyncPacket(1, List.of(capInfo), true);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ClientCapabilitySyncPacket.encode(outbound, buf);
        ClientCapabilitySyncPacket decoded = ClientCapabilitySyncPacket.decode(buf, id -> id == 3 ? capEntry : null);
        assertEquals(0, buf.readableBytes());

        ClientPayloadHandler.applyCapabilitySync(holder, decoded);

        assertEquals(42, cap.counter);
        assertEquals(12, cap.deltaAccum, "SyncTrackerUpdater should combine old value (5) and incoming delta (7)");
        assertEquals(Set.of("updated"), cap.tags);
    }

    @Test
    void testMalformedAndEmptyUpdatesDoNotOverwriteExistingData() throws Exception {
        AttachmentType<ClientCap> capType = AttachmentType.builder(ClientCap::new).build();
        CapabilityEntry capEntry = createCapEntry(capType);
        IAttachmentHolder holder = createInMemoryHolder();
        ClientCap cap = new ClientCap();
        holder.setData(capType, cap);

        // Packet with mid-stream corruption (valid counter=999 followed by invalid set size=257)
        FriendlyByteBuf corruptBuf = new FriendlyByteBuf(Unpooled.buffer());
        corruptBuf.writeInt(1); // entityId
        corruptBuf.writeInt(1); // capCount
        corruptBuf.writeInt(3); // capId
        corruptBuf.writeInt(2); // trackerCount
        corruptBuf.writeByte(0);
        corruptBuf.writeBoolean(true);
        corruptBuf.writeInt(999);
        corruptBuf.writeByte(2);
        corruptBuf.writeBoolean(true);
        corruptBuf.writeInt(257);

        ClientCapabilitySyncPacket corruptPacket = ClientCapabilitySyncPacket.decode(corruptBuf, id -> id == 3 ? capEntry : null);
        assertTrue(corruptPacket.capabilityData.isEmpty());

        ClientPayloadHandler.applyCapabilitySync(holder, corruptPacket);
        assertEquals(10, cap.counter, "Malformed packet must not partially overwrite existing int field");
        assertEquals(5, cap.deltaAccum);
        assertEquals(Set.of("existing"), cap.tags);

        // Edge-case malformed CapabilityInfo / out-of-bounds trackerId / null inputs
        CapabilityInfo nullCapInfo = new CapabilityInfo(0, null);
        CapabilityInfo oobTrackerInfo = new CapabilityInfo(3, capEntry);
        SyncEntry invalidIdEntry = new SyncEntry("counter", ClientCap.class.getField("counter"), 0, 99, true, new IntSyncTracker());
        oobTrackerInfo.changedEntries.add(new SyncTrackerData(invalidIdEntry, 777));

        ClientCapabilitySyncPacket badEntriesPacket = new ClientCapabilitySyncPacket(1, List.of(nullCapInfo, oobTrackerInfo), true);
        assertDoesNotThrow(() -> ClientPayloadHandler.applyCapabilitySync(holder, badEntriesPacket));
        assertDoesNotThrow(() -> ClientPayloadHandler.applyCapabilitySync(holder, null));
        assertDoesNotThrow(() -> ClientPayloadHandler.applyCapabilitySync(null, badEntriesPacket));

        assertEquals(10, cap.counter);
        assertEquals(5, cap.deltaAccum);
        assertEquals(Set.of("existing"), cap.tags);
    }
}
