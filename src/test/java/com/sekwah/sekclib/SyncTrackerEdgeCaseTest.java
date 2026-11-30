package com.sekwah.sekclib;

import com.sekwah.sekclib.capabilitysync.CapabilityEntry;
import com.sekwah.sekclib.capabilitysync.CapabilitySyncRegistry;
import com.sekwah.sekclib.capabilitysync.RegisterSyncTrackerTypeEvent;
import com.sekwah.sekclib.capabilitysync.SyncEntry;
import com.sekwah.sekclib.capabilitysync.annotation.Sync;
import com.sekwah.sekclib.capabilitysync.broadcaster.CapabilityInfo;
import com.sekwah.sekclib.capabilitysync.tracker.ISyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerData;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.BaseSyncTrackers;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.FloatSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IdentifierSetSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.IntSyncTracker;
import com.sekwah.sekclib.capabilitysync.tracker.implemented.StringSetSyncTracker;
import com.sekwah.sekclib.network.s2c.ClientCapabilitySyncPacket;
import com.sekwah.sekclib.registries.SekCLibRegistries;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class SyncTrackerEdgeCaseTest {

    @BeforeAll
    static void registerBaseTrackers() {
        if (CapabilitySyncRegistry.getTrackerSerializer(int.class) == null) {
            BaseSyncTrackers.registerSyncTrackerEvent(new RegisterSyncTrackerTypeEvent());
        }
    }

    public static class DecoderTestCap {
        public Set<String> strSet;
        public Set<Identifier> idSet;
        public int trailingInt;
        public String decoderBoom;
    }

    @Test
    void testNullSetRoundTripPreservesSubsequentBufferBytes() {
        StringSetSyncTracker strTracker = new StringSetSyncTracker();
        IdentifierSetSyncTracker idTracker = new IdentifierSetSyncTracker();
        IntSyncTracker intTracker = new IntSyncTracker();

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        strTracker.encode(null, buf);
        idTracker.encode(null, buf);
        intTracker.encode(4242, buf);

        assertNull(strTracker.decode(buf));
        assertNull(idTracker.decode(buf));
        assertEquals(4242, intTracker.decode(buf));
        assertEquals(0, buf.readableBytes());

        assertNull(strTracker.clone(null));
        assertNull(idTracker.clone(null));
        assertFalse(strTracker.shouldSend(null, strTracker.clone(null)));
        assertFalse(idTracker.shouldSend(null, idTracker.clone(null)));
    }

    @Test
    void testSetSyncTrackersFilterNullsTruncateElementsAndLongStrings() {
        StringSetSyncTracker strTracker = new StringSetSyncTracker();
        Set<String> hugeStrings = new HashSet<>();
        hugeStrings.add(null);
        String over256 = "a".repeat(300);
        hugeStrings.add(over256);
        for (int i = 0; i < 270; i++) {
            hugeStrings.add("item_" + String.format("%03d", i));
        }

        FriendlyByteBuf strBuf = new FriendlyByteBuf(Unpooled.buffer());
        assertDoesNotThrow(() -> strTracker.encode(hugeStrings, strBuf));
        Set<String> decodedStrings = strTracker.decode(strBuf);
        assertNotNull(decodedStrings);
        assertEquals(256, decodedStrings.size());
        assertFalse(decodedStrings.contains(null));
        assertTrue(decodedStrings.contains("a".repeat(256)));
        assertEquals(0, strBuf.readableBytes());

        IdentifierSetSyncTracker idTracker = new IdentifierSetSyncTracker();
        Set<Identifier> hugeIds = new HashSet<>();
        hugeIds.add(null);
        for (int i = 0; i < 270; i++) {
            hugeIds.add(Identifier.fromNamespaceAndPath("sekclib", "id_" + String.format("%03d", i)));
        }

        FriendlyByteBuf idBuf = new FriendlyByteBuf(Unpooled.buffer());
        assertDoesNotThrow(() -> idTracker.encode(hugeIds, idBuf));
        Set<Identifier> decodedIds = idTracker.decode(idBuf);
        assertNotNull(decodedIds);
        assertEquals(256, decodedIds.size());
        assertFalse(decodedIds.contains(null));
        assertEquals(0, idBuf.readableBytes());
    }

    @Test
    void testFloatSyncTrackerNegativeNaNAndMinSyncDiffOverride() {
        FloatSyncTracker unbounded = new FloatSyncTracker();
        assertFalse(unbounded.isUseBounds());
        assertFalse(unbounded.shouldSend(-10.05f, -10.0f));
        assertTrue(unbounded.shouldSend(-10.2f, -10.0f));

        assertTrue(unbounded.shouldSend(Float.NaN, 1.0f));
        assertTrue(unbounded.shouldSend(1.0f, Float.NaN));
        assertFalse(unbounded.shouldSend(Float.NaN, Float.NaN));

        FloatSyncTracker customDiff = new FloatSyncTracker() {
            @Override
            public float getMinSyncDiff() {
                return 0.5f;
            }
        };
        assertFalse(customDiff.shouldSend(10.2f, 10.0f));
        assertTrue(customDiff.shouldSend(10.5f, 10.0f));
    }

    @Test
    void testDecodeSyncTrackersCatchesDecoderExceptionAndValidatesEncodeBounds() throws Exception {
        CapabilityEntry entry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "decoder_exception_cap"),
                () -> null,
                DecoderTestCap.class
        );
        SyncTrackerSerializer<String> throwingDecoder = new SyncTrackerSerializer<>() {
            @Override
            public void encode(String objectToSend, FriendlyByteBuf outBuffer) {
                outBuffer.writeUtf(objectToSend);
            }

            @Override
            public String decode(FriendlyByteBuf inBuffer) {
                throw new DecoderException("simulated corrupt payload");
            }
        };
        entry.addSyncEntry(new SyncEntry("decoderBoom", DecoderTestCap.class.getField("decoderBoom"), 0, 0, true, throwingDecoder));

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeInt(1); // trackerCount
        buf.writeByte(0); // trackerId
        buf.writeBoolean(true);
        buf.writeUtf("payload");

        List<ISyncTrackerData> decoded = assertDoesNotThrow(() -> ClientCapabilitySyncPacket.decodeSyncTrackers(entry, buf));
        assertTrue(decoded.isEmpty());
        assertEquals(0, buf.readableBytes());

        // Validate encode bounds
        List<ISyncTrackerData> tooManyTrackers = new ArrayList<>();
        SyncEntry validEntry = entry.getSyncEntries().get(0);
        for (int i = 0; i < ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES + 1; i++) {
            tooManyTrackers.add(new SyncTrackerData(validEntry, "x"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> ClientCapabilitySyncPacket.encodeSyncTrackers(tooManyTrackers, new FriendlyByteBuf(Unpooled.buffer())));

        SyncEntry badIdEntry = new SyncEntry("decoderBoom", DecoderTestCap.class.getField("decoderBoom"), 0, 256, true, throwingDecoder);
        assertThrows(IllegalArgumentException.class,
                () -> ClientCapabilitySyncPacket.encodeSyncTrackers(List.of(new SyncTrackerData(badIdEntry, "x")), new FriendlyByteBuf(Unpooled.buffer())));

        List<CapabilityInfo> tooManyCaps = new ArrayList<>();
        for (int i = 0; i < ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES + 1; i++) {
            tooManyCaps.add(new CapabilityInfo(i, entry));
        }
        ClientCapabilitySyncPacket tooManyCapsPacket = new ClientCapabilitySyncPacket(1, tooManyCaps, true);
        assertThrows(IllegalArgumentException.class,
                () -> ClientCapabilitySyncPacket.encode(tooManyCapsPacket, new FriendlyByteBuf(Unpooled.buffer())));
    }

    public static class NonPublicSyncCap {
        @Sync
        public int validField = 1;

        @Sync
        private int secretField = 2;
    }

    public static class UnsupportedTypeSyncCap {
        @Sync
        public int validField = 1;

        @Sync
        public Object unsupportedField = new Object();
    }

    public static class TooManyFieldsSyncCap {
        @Sync public int f000, f001, f002, f003, f004, f005, f006, f007, f008, f009;
        @Sync public int f010, f011, f012, f013, f014, f015, f016, f017, f018, f019;
        @Sync public int f020, f021, f022, f023, f024, f025, f026, f027, f028, f029;
        @Sync public int f030, f031, f032, f033, f034, f035, f036, f037, f038, f039;
        @Sync public int f040, f041, f042, f043, f044, f045, f046, f047, f048, f049;
        @Sync public int f050, f051, f052, f053, f054, f055, f056, f057, f058, f059;
        @Sync public int f060, f061, f062, f063, f064, f065, f066, f067, f068, f069;
        @Sync public int f070, f071, f072, f073, f074, f075, f076, f077, f078, f079;
        @Sync public int f080, f081, f082, f083, f084, f085, f086, f087, f088, f089;
        @Sync public int f090, f091, f092, f093, f094, f095, f096, f097, f098, f099;
        @Sync public int f100, f101, f102, f103, f104, f105, f106, f107, f108, f109;
        @Sync public int f110, f111, f112, f113, f114, f115, f116, f117, f118, f119;
        @Sync public int f120, f121, f122, f123, f124, f125, f126, f127, f128, f129;
        @Sync public int f130, f131, f132, f133, f134, f135, f136, f137, f138, f139;
        @Sync public int f140, f141, f142, f143, f144, f145, f146, f147, f148, f149;
        @Sync public int f150, f151, f152, f153, f154, f155, f156, f157, f158, f159;
        @Sync public int f160, f161, f162, f163, f164, f165, f166, f167, f168, f169;
        @Sync public int f170, f171, f172, f173, f174, f175, f176, f177, f178, f179;
        @Sync public int f180, f181, f182, f183, f184, f185, f186, f187, f188, f189;
        @Sync public int f190, f191, f192, f193, f194, f195, f196, f197, f198, f199;
        @Sync public int f200, f201, f202, f203, f204, f205, f206, f207, f208, f209;
        @Sync public int f210, f211, f212, f213, f214, f215, f216, f217, f218, f219;
        @Sync public int f220, f221, f222, f223, f224, f225, f226, f227, f228, f229;
        @Sync public int f230, f231, f232, f233, f234, f235, f236, f237, f238, f239;
        @Sync public int f240, f241, f242, f243, f244, f245, f246, f247, f248, f249;
        @Sync public int f250, f251, f252, f253, f254, f255, f256;
    }

    @Test
    void testCapabilitySyncRegistryRejectsNonPublicUnsupportedAndOver256Atomically() {
        int sizeBefore = SekCLibRegistries.CAPABILITY_REGISTRY.size();

        Identifier nonPublicId = Identifier.fromNamespaceAndPath("sekclib", "non_public_cap");
        IllegalStateException nonPublicEx = assertThrows(IllegalStateException.class,
                () -> CapabilitySyncRegistry.registerPlayerCap(nonPublicId, () -> null, NonPublicSyncCap.class));
        assertTrue(nonPublicEx.getMessage().contains("must be public"));
        assertFalse(SekCLibRegistries.CAPABILITY_REGISTRY.containsKey(nonPublicId),
                "Failed non-public registration must not leave partial entry in registry");
        assertEquals(sizeBefore, SekCLibRegistries.CAPABILITY_REGISTRY.size());

        Identifier unsupportedId = Identifier.fromNamespaceAndPath("sekclib", "unsupported_cap");
        assertThrows(IllegalStateException.class,
                () -> CapabilitySyncRegistry.registerPlayerCap(unsupportedId, () -> null, UnsupportedTypeSyncCap.class));
        assertFalse(SekCLibRegistries.CAPABILITY_REGISTRY.containsKey(unsupportedId),
                "Failed unsupported type registration must not leave partial entry in registry");
        assertEquals(sizeBefore, SekCLibRegistries.CAPABILITY_REGISTRY.size());

        Identifier tooManyId = Identifier.fromNamespaceAndPath("sekclib", "too_many_fields_cap");
        assertThrows(IllegalStateException.class,
                () -> CapabilitySyncRegistry.registerPlayerCap(tooManyId, () -> null, TooManyFieldsSyncCap.class));
        assertFalse(SekCLibRegistries.CAPABILITY_REGISTRY.containsKey(tooManyId),
                "Failed >256 fields registration must not leave partial entry in registry");
        assertEquals(sizeBefore, SekCLibRegistries.CAPABILITY_REGISTRY.size());
    }

    @Test
    void testSetSyncTrackersThrowDecoderExceptionOnInvalidSizesAndDrainBuffer() {
        StringSetSyncTracker strTracker = new StringSetSyncTracker();
        IdentifierSetSyncTracker idTracker = new IdentifierSetSyncTracker();

        for (int badSize : new int[]{-5, 257}) {
            FriendlyByteBuf strBuf = new FriendlyByteBuf(Unpooled.buffer());
            strBuf.writeInt(badSize);
            strBuf.writeUtf("trailing");
            assertThrows(DecoderException.class, () -> strTracker.decode(strBuf));
            assertEquals(0, strBuf.readableBytes(), "Invalid StringSet size " + badSize + " should drain buffer");

            FriendlyByteBuf idBuf = new FriendlyByteBuf(Unpooled.buffer());
            idBuf.writeInt(badSize);
            idBuf.writeInt(1234);
            assertThrows(DecoderException.class, () -> idTracker.decode(idBuf));
            assertEquals(0, idBuf.readableBytes(), "Invalid IdentifierSet size " + badSize + " should drain buffer");
        }
    }

    @Test
    void testDecodeSyncTrackersRejectsPartialEntriesOnMidStreamCorruption() throws Exception {
        CapabilityEntry entry = new CapabilityEntry(
                Identifier.fromNamespaceAndPath("sekclib", "mid_stream_corrupt_cap"),
                () -> null,
                DecoderTestCap.class
        );
        entry.addSyncEntry(new SyncEntry("trailingInt", DecoderTestCap.class.getField("trailingInt"), 0, 0, true, new IntSyncTracker()));
        entry.addSyncEntry(new SyncEntry("strSet", DecoderTestCap.class.getField("strSet"), 0, 1, true, new StringSetSyncTracker()));

        // Entry 0 is valid (int = 123), Entry 1 has invalid set size 257 -> entire tracker list must be rejected
        FriendlyByteBuf corruptSetBuf = new FriendlyByteBuf(Unpooled.buffer());
        corruptSetBuf.writeInt(2); // trackerCount
        corruptSetBuf.writeByte(0);
        corruptSetBuf.writeBoolean(true);
        corruptSetBuf.writeInt(123);
        corruptSetBuf.writeByte(1);
        corruptSetBuf.writeBoolean(true);
        corruptSetBuf.writeInt(257);
        corruptSetBuf.writeUtf("unreached");

        List<ISyncTrackerData> decodedFromCorruptSet = ClientCapabilitySyncPacket.decodeSyncTrackers(entry, corruptSetBuf);
        assertTrue(decodedFromCorruptSet.isEmpty(), "Mid-stream DecoderException must not return partial trackers");
        assertEquals(0, corruptSetBuf.readableBytes());

        // Same corruption inside full packet decode: no partial CapabilityInfo should be emitted
        int capId = 7;
        FriendlyByteBuf packetBuf = new FriendlyByteBuf(Unpooled.buffer());
        packetBuf.writeInt(42); // entityId
        packetBuf.writeInt(1);  // capCount
        packetBuf.writeInt(capId);
        packetBuf.writeInt(2);  // trackerCount
        packetBuf.writeByte(0);
        packetBuf.writeBoolean(true);
        packetBuf.writeInt(123);
        packetBuf.writeByte(1);
        packetBuf.writeBoolean(true);
        packetBuf.writeInt(-5);

        ClientCapabilitySyncPacket packet = ClientCapabilitySyncPacket.decode(packetBuf, id -> id == capId ? entry : null);
        assertTrue(packet.capabilityData.isEmpty(), "Corrupted capability entry must not add partial CapabilityInfo");
        assertEquals(0, packetBuf.readableBytes());

        // Entry 0 valid, Entry 1 truncated mid-header
        FriendlyByteBuf truncatedMidBuf = new FriendlyByteBuf(Unpooled.buffer());
        truncatedMidBuf.writeInt(2);
        truncatedMidBuf.writeByte(0);
        truncatedMidBuf.writeBoolean(true);
        truncatedMidBuf.writeInt(99);
        truncatedMidBuf.writeByte(1); // missing hasData boolean

        List<ISyncTrackerData> decodedTruncated = ClientCapabilitySyncPacket.decodeSyncTrackers(entry, truncatedMidBuf);
        assertTrue(decodedTruncated.isEmpty(), "Mid-stream truncation must not return partial trackers");
        assertEquals(0, truncatedMidBuf.readableBytes());
    }

    @Test
    void testFloatSyncTrackerSignedZeroAndBoundedSubDiffSuppression() {
        FloatSyncTracker unbounded = new FloatSyncTracker();
        assertFalse(unbounded.shouldSend(-0.0f, 0.0f));
        assertFalse(unbounded.shouldSend(0.0f, -0.0f));

        FloatSyncTracker bounded = new FloatSyncTracker(0.0f, 100.0f);
        assertFalse(bounded.shouldSend(-0.0f, 0.0f), "-0.0f and +0.0f at min bound must not sync");
        assertFalse(bounded.shouldSend(0.0f, -0.0f), "+0.0f and -0.0f at min bound must not sync");

        // Transition onto min/max bound still syncs even for sub-threshold diffs
        assertTrue(bounded.shouldSend(0.0f, 0.05f));
        assertTrue(bounded.shouldSend(100.0f, 99.95f));

        // Repeated values already at/beyond the same bound with sub-MIN_SYNC_DIFF change must be suppressed
        assertFalse(bounded.shouldSend(-0.02f, 0.0f));
        assertFalse(bounded.shouldSend(-0.05f, -0.02f));
        assertFalse(bounded.shouldSend(100.04f, 100.0f));
        assertFalse(bounded.shouldSend(100.08f, 100.04f));

        // Meaningful out-of-bounds changes (>= MIN_SYNC_DIFF) still sync
        assertTrue(bounded.shouldSend(-0.2f, 0.0f));
        assertTrue(bounded.shouldSend(100.2f, 100.0f));
    }
}
