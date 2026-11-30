package com.sekwah.sekclib.capabilitysync.tracker.implemented;

import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import net.minecraft.network.FriendlyByteBuf;

import java.util.Objects;

public class FloatSyncTracker implements SyncTrackerSerializer<Float> {

    public static final float MIN_SYNC_DIFF = 0.1f;
    private final float min;
    private final float max;
    private final boolean useBounds;

    public FloatSyncTracker() {
        this.min = 0.0f;
        this.max = Float.MAX_VALUE;
        this.useBounds = false;
    }

    public FloatSyncTracker(float min, float max) {
        this.min = min;
        this.max = max;
        this.useBounds = true;
    }

    public float getMinSyncDiff() {
        return MIN_SYNC_DIFF;
    }

    public float getMin() {
        return min;
    }

    public float getMax() {
        return max;
    }

    public boolean isUseBounds() {
        return useBounds;
    }

    @Override
    public void encode(Float objectToSend, FriendlyByteBuf outBuffer) {
        outBuffer.writeFloat(objectToSend);
    }

    @Override
    public Float decode(FriendlyByteBuf inBuffer) {
        return inBuffer.readFloat();
    }

    @Override
    public boolean shouldSend(Float currentValue, Float sendValue) {
        if (sendValue == null) {
            return currentValue != null;
        }
        if (currentValue == null) {
            return true;
        }
        boolean currentIsNaN = Float.isNaN(currentValue);
        boolean sendIsNaN = Float.isNaN(sendValue);
        if (currentIsNaN != sendIsNaN) {
            return true;
        }
        if (currentIsNaN) {
            return false;
        }
        if (Objects.equals(currentValue, sendValue)) {
            return false;
        }
        // Always sync when reaching the configured min or max bounds
        if (this.useBounds && (currentValue <= this.min || currentValue >= this.max)) {
            return true;
        }
        return Math.abs(currentValue - sendValue) >= getMinSyncDiff();
    }
}
