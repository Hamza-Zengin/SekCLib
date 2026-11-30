package com.sekwah.sekclib;

import com.sekwah.sekclib.capabilitysync.capability.SyncDataCapabilityHandler;
import com.sekwah.sekclib.registries.SekCLibRegistries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(SekCLib.MOD_ID)
public class SekCLib {

    public static final String MOD_ID = "sekclib";

    public static final Logger LOGGER = LogManager.getLogger("SekC Lib");

    public SekCLib(IEventBus modEventBus, ModContainer modContainer) {
        SyncDataCapabilityHandler.ATTACHMENT_TYPES.register(modEventBus);
        modEventBus.addListener(SekCLibRegistries::registerRegistries);
        modEventBus.addListener(SekCLibRegistries::registerCapabilityEntries);
        registerGameTestsIfEnabled(modEventBus);
    }

    private static void registerGameTestsIfEnabled(IEventBus modEventBus) {
        if (!isGameTestEnabled()) {
            return;
        }
        try {
            Class<?> gameTests = Class.forName("com.sekwah.sekclib.gametest.SekCLibGameTests");
            gameTests.getMethod("register", IEventBus.class).invoke(null, modEventBus);
        } catch (ClassNotFoundException ignored) {
            // GameTest classes are excluded from production JARs.
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to register SekCLib GameTests", e);
        }
    }

    private static boolean isGameTestEnabled() {
        if (Boolean.getBoolean("neoforge.enableGameTest")) {
            return true;
        }
        String namespaces = System.getProperty("neoforge.enabledGameTestNamespaces", "");
        if (namespaces.isBlank()) {
            return false;
        }
        for (String ns : namespaces.split(",")) {
            if (MOD_ID.equals(ns.trim())) {
                return true;
            }
        }
        return false;
    }

}
