# SekCLib (SekCore Library)

<div align="center">

![SekCLib Logo](logo.png)

**A lightweight, high-performance Minecraft NeoForge networking and capability synchronization library.**

[![Minecraft](https://img.shields.io/badge/Minecraft-26.3-brightgreen.svg)](https://minecraft.net/)
[![NeoForge](https://img.shields.io/badge/NeoForge-26.3.0.83+-orange.svg)](https://neoforged.net/)
[![Version](https://img.shields.io/badge/Version-0.2.0-blue.svg)](https://github.com/Hamza-Zengin/SekCLib/releases)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-25-red.svg)](https://www.oracle.com/java/)

</div>

---

## 🌟 Overview

**SekCLib** is designed to eliminate boilerplate code when developing Minecraft NeoForge mods, specifically around:
- **Capability Synchronization**: Sync player and entity capabilities between server and client with declarative `@Sync` annotations.
- **Network Rate Throttling**: Configure minimum tick intervals (`minTicks`) and private vs. global tracking scopes to optimize server network bandwidth.
- **Server-to-Client Motion**: Apply velocity from server side with client-side prediction and ground drag avoidance.
- **Utility Tools**: Fast color conversions, hue shifting, and humanoid mesh generators for custom renderers.

---

## 📦 Features

### 1. Declarative Capability Sync (`@Sync`)
Annotate **public** fields in your capability class to automatically track changes and broadcast them to tracking clients:

```java
import com.sekwah.sekclib.capabilitysync.annotation.Sync;

public class MyPlayerData {

    // Sync to all tracking clients with a 5-tick minimum cooldown
    @Sync(minTicks = 5, syncGlobally = true)
    public float mana = 100f;

    // Sync only to the owner player (private UI data)
    @Sync(syncGlobally = false)
    public int secretQuestProgress = 0;

    public float getMana() { return mana; }
    public void setMana(float mana) { this.mana = mana; }
}
```

### 2. Supported Trackers Out of the Box
- `int` / `Integer` (`IntSyncTracker`)
- `float` / `Float` (`FloatSyncTracker` — with `0.1f` epsilon delta tracking)
- `boolean` / `Boolean` (`BoolSyncTracker`)
- `byte` / `Byte` (`ByteSyncTracker`)
- `String` (`StringSyncTracker`)
- `Vec3` (`Vec3SyncTracker`)
- `Identifier` (`IdentifierSyncTracker`)
- `CompoundTag` (`CompoundTagSyncTracker`)
- `Set<Identifier>` / `HashSet<Identifier>` (`IdentifierSetSyncTracker`)
- `Set<String>` / `HashSet<String>` (`StringSetSyncTracker`)

### 3. Custom Sync Tracker Types
Register your own serializers for complex objects in your mod:

```java
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

@EventBusSubscriber(modid = "your_mod_id")
public class ModSyncTrackers {

    @SubscribeEvent
    public static void registerSyncTrackers(RegisterSyncTrackerTypeEvent event) {
        event.registerSyncTracker(MyCustomData.class, new MyCustomDataSyncTracker());
    }
}
```

### 4. Player Velocity & Motion
Set entity velocity from the server without jitter or ground drag:

```java
import com.sekwah.sekclib.util.PlayerUtil;
import net.minecraft.world.phys.Vec3;

// Propel player forward and upward, ignoring immediate ground friction
PlayerUtil.setVelocity(player, new Vec3(1.2, 0.8, 1.2), true);
```

### 5. Color Utilities
```java
import com.sekwah.sekclib.util.ColorUtil;
import java.awt.Color;

Color vibrant = ColorUtil.recalculateHue(180f, 65);
int mcColorInt = ColorUtil.colorToInt(vibrant);
```

### 6. Humanoid Model & Box Utilities
Create a blank `MeshDefinition` with all required vanilla `HumanoidModel` root parts (`head`, `hat`, `body`, `right_arm`, `left_arm`, `right_leg`, `left_leg`) for custom armor layers:
```java
import com.sekwah.sekclib.util.ModelUtils;
import net.minecraft.client.model.geom.builders.MeshDefinition;

MeshDefinition mesh = ModelUtils.createBlankHumanoidMesh();
```

---

## 🚀 Adding SekCLib as a Dependency

### Option A: Local Jar (Recommended for FlatDir)
Place `SekCLib-0.2.0.jar` inside your mod's `libs/` folder:

```groovy
dependencies {
    implementation files("libs/SekCLib-0.2.0.jar")
}
```

### Option B: Maven / GitHub Packages
> **Note:** GitHub Packages requires authentication even for public repositories. Set `gpr.user`/`gpr.key` (or `GITHUB_ACTOR`/`GITHUB_TOKEN`) with a GitHub personal access token that has the `read:packages` scope.

```groovy
repositories {
    maven {
        name = "GitHubPackages"
        url = uri("https://maven.pkg.github.com/hamza-zengin/sekclib")
        credentials {
            username = project.findProperty("gpr.user") ?: System.getenv("GITHUB_ACTOR")
            password = project.findProperty("gpr.key") ?: System.getenv("GITHUB_TOKEN")
        }
    }
}

dependencies {
    implementation "com.sekwah:sekclib:0.2.0"
}
```

### `neoforge.mods.toml` Dependency Declaration
```toml
[[dependencies.your_mod_id]]
    modId="sekclib"
    type="required"
    versionRange="[0.2.0,1.0.0)"
    ordering="AFTER"
    side="BOTH"
```

---

## 🛡️ Multiplayer Safety & Architecture

- **Packet Validation**: `ClientCapabilitySyncPacket` enforces bounds checks on tracker and capability counts, mitigating corrupted packets or malformed network injections.
- **Null Safety**: Client packets safely discard payloads if the client world is unloading or unmapped capabilities are received.
- **Throttling**: The `minTicks` property on `@Sync` protects against packet flooding on high-frequency capability mutations.
- **Performance Optimized**: Client-side tick overhead for non-player entities is bypassed completely, and capability lookups on server are strictly gated to eliminate unneeded iterations.

---

## 🛠️ Building from Source

```bash
git clone https://github.com/Hamza-Zengin/SekCLib.git
cd SekCLib
./gradlew build
```

The resulting jars will be placed in `build/libs/`:
- `SekCLib-0.2.0.jar` (universal mod jar)
- `SekCLib-0.2.0-sources.jar` (source code)

---

## 📄 License
This project is licensed under the [MIT License](LICENSE).
Originally developed by Sekwah, maintained and hardened by Hamza Zengin.
