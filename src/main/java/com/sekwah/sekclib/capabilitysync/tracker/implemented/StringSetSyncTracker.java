package com.sekwah.sekclib.capabilitysync.tracker.implemented;

import com.sekwah.sekclib.SekCLib;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerClone;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class StringSetSyncTracker implements SyncTrackerSerializer<Set<String>>, SyncTrackerClone<Set<String>> {

    private static final int MAX_ELEMENTS = 256;
    private static final int MAX_STRING_LENGTH = 256;

    @Override
    public void encode(Set<String> objectToSend, FriendlyByteBuf outBuffer) {
        if (objectToSend == null) {
            outBuffer.writeInt(-1);
            return;
        }
        List<String> validElements = new ArrayList<>(Math.min(objectToSend.size(), MAX_ELEMENTS));
        for (String str : objectToSend) {
            if (str != null) {
                validElements.add(str);
            }
        }
        Collections.sort(validElements);
        if (validElements.size() > MAX_ELEMENTS) {
            SekCLib.LOGGER.warn("StringSetSyncTracker truncating set of size {} to {} elements", validElements.size(), MAX_ELEMENTS);
            validElements = validElements.subList(0, MAX_ELEMENTS);
        }
        outBuffer.writeInt(validElements.size());
        for (String str : validElements) {
            if (str.length() > MAX_STRING_LENGTH) {
                SekCLib.LOGGER.warn("StringSetSyncTracker truncating string of length {} to {} characters", str.length(), MAX_STRING_LENGTH);
                str = str.substring(0, MAX_STRING_LENGTH);
            }
            outBuffer.writeUtf(str, MAX_STRING_LENGTH);
        }
    }

    @Override
    public Set<String> decode(FriendlyByteBuf inBuffer) {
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
        Set<String> set = HashSet.newHashSet(size);
        for (int i = 0; i < size; i++) {
            set.add(inBuffer.readUtf(MAX_STRING_LENGTH));
        }
        return set;
    }

    @Override
    public Set<String> clone(Set<String> data) {
        return data != null ? new HashSet<>(data) : null;
    }
}
