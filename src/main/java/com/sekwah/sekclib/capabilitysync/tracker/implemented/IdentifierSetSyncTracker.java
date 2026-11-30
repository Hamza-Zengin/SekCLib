package com.sekwah.sekclib.capabilitysync.tracker.implemented;

import com.sekwah.sekclib.SekCLib;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerClone;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class IdentifierSetSyncTracker implements SyncTrackerSerializer<Set<Identifier>>, SyncTrackerClone<Set<Identifier>> {

    private static final int MAX_ELEMENTS = 256;

    @Override
    public void encode(Set<Identifier> objectToSend, FriendlyByteBuf outBuffer) {
        if (objectToSend == null) {
            outBuffer.writeInt(-1);
            return;
        }
        List<Identifier> validElements = new ArrayList<>(Math.min(objectToSend.size(), MAX_ELEMENTS));
        for (Identifier loc : objectToSend) {
            if (loc != null) {
                validElements.add(loc);
            }
        }
        Collections.sort(validElements);
        if (validElements.size() > MAX_ELEMENTS) {
            SekCLib.LOGGER.warn("IdentifierSetSyncTracker truncating set of size {} to {} elements", validElements.size(), MAX_ELEMENTS);
            validElements = validElements.subList(0, MAX_ELEMENTS);
        }
        outBuffer.writeInt(validElements.size());
        for (Identifier loc : validElements) {
            outBuffer.writeIdentifier(loc);
        }
    }

    @Override
    public Set<Identifier> decode(FriendlyByteBuf inBuffer) {
        int size = inBuffer.readInt();
        if (size == -1) {
            return null;
        }
        if (size < 0 || size > MAX_ELEMENTS) {
            inBuffer.skipBytes(inBuffer.readableBytes());
            throw new DecoderException("Invalid set size: " + size);
        }
        if (size == 0) {
            return new HashSet<>();
        }
        Set<Identifier> set = HashSet.newHashSet(size);
        for (int i = 0; i < size; i++) {
            set.add(inBuffer.readIdentifier());
        }
        return set;
    }

    @Override
    public Set<Identifier> clone(Set<Identifier> data) {
        return data != null ? new HashSet<>(data) : null;
    }
}
