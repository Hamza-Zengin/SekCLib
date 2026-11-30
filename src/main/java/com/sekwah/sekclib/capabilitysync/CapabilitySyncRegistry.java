package com.sekwah.sekclib.capabilitysync;

import com.sekwah.sekclib.SekCLib;
import com.sekwah.sekclib.capabilitysync.annotation.Sync;
import com.sekwah.sekclib.capabilitysync.tracker.SyncTrackerSerializer;
import com.sekwah.sekclib.network.s2c.ClientCapabilitySyncPacket;
import com.sekwah.sekclib.registries.SekCLibRegistries;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.*;
import java.util.function.Supplier;

/**
 * Registry for capability synchronization entries and serializers.
 */
public class CapabilitySyncRegistry {

    private static final Map<Type, SyncTrackerSerializer> SYNC_TRACKER_SERIALIZER = new HashMap<>();
    private static volatile List<CapabilityEntry> cachedCapabilities;
    private static volatile List<CapabilityEntry> cachedPlayerCapabilities = Collections.emptyList();
    private static volatile List<CapabilityEntry> cachedEntityCapabilities = Collections.emptyList();
    private static volatile boolean cachedHasEntityCapabilities;

    public static void registerPlayerCap(Identifier resourceSyncName, AttachmentType<?> attachmentType, Class<?> clazz) {
        registerPlayerCap(resourceSyncName, () -> attachmentType, clazz, null);
    }

    public static void registerPlayerCap(Identifier resourceSyncName, Supplier<? extends AttachmentType<?>> attachmentType, Class<?> clazz) {
        registerPlayerCap(resourceSyncName, attachmentType, clazz, null);
    }

    public static void registerEntityCap(Identifier resourceSyncName, AttachmentType<?> attachmentType, Class<?> clazz) {
        registerCap(resourceSyncName, () -> attachmentType, clazz, null, true);
    }

    public static void registerEntityCap(Identifier resourceSyncName, Supplier<? extends AttachmentType<?>> attachmentType, Class<?> clazz) {
        registerCap(resourceSyncName, attachmentType, clazz, null, true);
    }

    public static void registerEntityCap(Identifier resourceSyncName,
                                         Supplier<? extends AttachmentType<?>> attachmentType,
                                         Class<?> clazz,
                                         RegisterEvent.RegisterHelper<CapabilityEntry> registerHelper) {
        registerCap(resourceSyncName, attachmentType, clazz, registerHelper, true);
    }

    /**
     * @param resourceSyncName the registry id for client/server sync
     * @param attachmentType   the attachment type supplier to process
     * @param clazz            so that the fields can be pre-grabbed.
     * @param registerHelper   optional RegisterEvent helper for NeoForge registry lifecycle
     */
    public static void registerPlayerCap(Identifier resourceSyncName,
                                         Supplier<? extends AttachmentType<?>> attachmentType,
                                         Class<?> clazz,
                                         RegisterEvent.RegisterHelper<CapabilityEntry> registerHelper) {
        registerCap(resourceSyncName, attachmentType, clazz, registerHelper, false);
    }

    private static void registerCap(Identifier resourceSyncName,
                                    Supplier<? extends AttachmentType<?>> attachmentType,
                                    Class<?> clazz,
                                    RegisterEvent.RegisterHelper<CapabilityEntry> registerHelper,
                                    boolean entitySync) {
        List<Field> values = Arrays.stream(clazz.getDeclaredFields())
                .filter(value -> value.isAnnotationPresent(Sync.class))
                .sorted(Comparator.comparing(Field::getName)).toList();

        if (values.size() > ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES) {
            throw new IllegalStateException("Failed to register capability sync for " + resourceSyncName
                    + ": found " + values.size() + " @Sync fields, exceeding maximum of "
                    + ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES);
        }

        List<String> errors = new ArrayList<>();
        List<SyncEntry> syncEntries = new ArrayList<>(values.size());
        int trackerId = 0;
        for (Field field : values) {
            boolean validField = true;
            if (!Modifier.isPublic(field.getModifiers())) {
                String message = String.format("@Sync field must be public. (Class: %s, Field: %s)", clazz.getName(), field.getName());
                SekCLib.LOGGER.error(message);
                errors.add(message);
                validField = false;
            }
            Sync sync = field.getAnnotation(Sync.class);
            Type fieldType = field.getGenericType();
            SyncTrackerSerializer serializer = SYNC_TRACKER_SERIALIZER.get(fieldType);
            if (serializer == null) {
                serializer = SYNC_TRACKER_SERIALIZER.get(field.getType());
            }

            if (serializer == null) {
                String message = String.format("@Sync used on unsupported type %s (generic: %s). (Class: %s, Field: %s)", field.getType().getName(), fieldType.getTypeName(), clazz.getName(), field.getName());
                SekCLib.LOGGER.error(message);
                errors.add(message);
                validField = false;
            }
            if (!validField) {
                continue;
            }
            if (trackerId >= ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES) {
                String message = String.format("Exceeded maximum of %d @Sync fields on capability %s", ClientCapabilitySyncPacket.MAX_SYNC_ENTRIES, resourceSyncName);
                SekCLib.LOGGER.error(message);
                errors.add(message);
                break;
            }
            try {
                SyncEntry entry = new SyncEntry(field.getName(), field, sync.minTicks(), trackerId, sync.syncGlobally(), serializer);
                syncEntries.add(entry);
                trackerId++;
            } catch (IllegalAccessException e) {
                String message = String.format("There was a problem un-reflecting (Class: %s, Field: %s)", clazz.getName(), field.getName());
                SekCLib.LOGGER.error(message);
                errors.add(message);
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("Failed to register player capability sync for " + resourceSyncName + ":\n" + String.join("\n", errors));
        }

        CapabilityEntry capabilityEntry = new CapabilityEntry(resourceSyncName, attachmentType, clazz, entitySync);
        for (SyncEntry entry : syncEntries) {
            capabilityEntry.addSyncEntry(entry);
        }
        if (registerHelper != null) {
            registerHelper.register(resourceSyncName, capabilityEntry);
        } else {
            Registry.register(SekCLibRegistries.CAPABILITY_REGISTRY, resourceSyncName, capabilityEntry);
        }
        cachedCapabilities = null;
    }

    public static void registerSyncTrackerType(Type type, SyncTrackerSerializer syncTracker) {
        SYNC_TRACKER_SERIALIZER.put(type, syncTracker);
    }

    public static void registerSyncTrackerType(Class clazz, SyncTrackerSerializer syncTracker) {
        SYNC_TRACKER_SERIALIZER.put(clazz, syncTracker);
    }

    public static SyncTrackerSerializer getTrackerSerializer(Type type) {
        return SYNC_TRACKER_SERIALIZER.get(type);
    }

    public static SyncTrackerSerializer getTrackerSerializer(Class clazz) {
        return SYNC_TRACKER_SERIALIZER.get(clazz);
    }

    public static boolean hasEntityCapabilities() {
        getPlayerCapabilities();
        return cachedHasEntityCapabilities;
    }

    public static Collection<CapabilityEntry> getPlayerOnlyCapabilities() {
        getPlayerCapabilities();
        return cachedPlayerCapabilities;
    }

    public static Collection<CapabilityEntry> getEntityCapabilities() {
        getPlayerCapabilities();
        return cachedEntityCapabilities;
    }

    public static Collection<CapabilityEntry> getCapabilitiesForEntity(LivingEntity entity) {
        if (entity == null) {
            return Collections.emptyList();
        }
        return entity instanceof Player ? getPlayerOnlyCapabilities() : getEntityCapabilities();
    }

    public static List<CapabilityEntry> filterCapabilitiesForEntity(LivingEntity entity, Collection<CapabilityEntry> capabilities) {
        if (entity == null || capabilities == null || capabilities.isEmpty()) {
            return Collections.emptyList();
        }
        boolean isPlayer = entity instanceof Player;
        List<CapabilityEntry> filtered = new ArrayList<>();
        for (CapabilityEntry entry : capabilities) {
            if (isPlayer != entry.isEntitySync()) {
                filtered.add(entry);
            }
        }
        return filtered;
    }

    /**
     * @return list of capabilities for syncing later
     */
    public static Collection<CapabilityEntry> getPlayerCapabilities() {
        List<CapabilityEntry> cached = cachedCapabilities;
        int registrySize = SekCLibRegistries.CAPABILITY_REGISTRY.size();
        if (cached == null || cached.size() != registrySize) {
            rebuildCapabilityCache(registrySize);
            cached = cachedCapabilities;
        }
        return cached;
    }

    private static synchronized void rebuildCapabilityCache(int expectedRegistrySize) {
        List<CapabilityEntry> current = cachedCapabilities;
        if (current != null && current.size() == expectedRegistrySize) {
            return;
        }
        List<CapabilityEntry> all = SekCLibRegistries.CAPABILITY_REGISTRY.stream().toList();
        List<CapabilityEntry> playerOnly = new ArrayList<>();
        List<CapabilityEntry> entityOnly = new ArrayList<>();
        for (CapabilityEntry entry : all) {
            if (entry.isEntitySync()) {
                entityOnly.add(entry);
            } else {
                playerOnly.add(entry);
            }
        }
        cachedPlayerCapabilities = List.copyOf(playerOnly);
        cachedEntityCapabilities = List.copyOf(entityOnly);
        cachedHasEntityCapabilities = !entityOnly.isEmpty();
        cachedCapabilities = all;
    }
}
