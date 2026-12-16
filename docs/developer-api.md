---
title: Developer Reference
nav_order: 11
has_children: true
---

# Developer Reference

This section is for plugin developers integrating with or extending EzEconomy.

## Contents

| Page | Description |
| --- | --- |
| [API Guide](api/README) | EzEconomyAPI usage, Vault hook, events, and multi-currency examples |
| [Custom Storage Providers](api/storage-provider) | Implement your own storage backend |
| [Testing Guide](testing) | Running tests and JaCoCo coverage reports |
| [Storage Architecture](storage/storage) | Backend design, data safety, and concurrency model |

## Quick Reference

EzEconomy exposes a versioned public API under `com.skyblockexp.ezeconomy.api`.

### Maven dependency

EzEconomy is published through [JitPack](https://jitpack.io/#ez-plugins/EzEconomy). Replace `VERSION` with a release tag newer than `v3.3.0`, or with a commit hash. Tags up to `v3.3.0` may not build on JitPack.

```xml
<repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
</repository>

<dependency>
    <groupId>com.github.ez-plugins.EzEconomy</groupId>
    <artifactId>ezeconomy-bukkit</artifactId>
    <version>VERSION</version>
    <scope>provided</scope>
</dependency>
```

Gradle:

```groovy
repositories {
    maven { url 'https://jitpack.io' }
}

dependencies {
    compileOnly 'com.github.ez-plugins.EzEconomy:ezeconomy-bukkit:VERSION'
}
```

### Basic usage

Add `depend: [EzEconomy]` (or `softdepend`) to your `plugin.yml`, then:

```java
EzEconomyPlugin ezEconomy = (EzEconomyPlugin) Bukkit.getPluginManager().getPlugin("EzEconomy");
EzEconomyAPI api = new EzEconomyAPI(ezEconomy.getStorageOrWarn());

// Deposit funds
api.deposit(playerUuid, "dollar", 100.0);

// Get balance
double balance = api.getBalance(playerUuid, "dollar").getBalance();
```

Call `getStorageOrWarn()` each time you need the storage rather than keeping the API object: it first writes any balance changes still waiting from Vault.

See [API Guide](api/README) for full examples, event listeners, and multi-currency usage.
