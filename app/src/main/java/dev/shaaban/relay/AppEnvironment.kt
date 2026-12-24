package dev.shaaban.relay

val appEnvironment = if (BuildConfig.APPLICATION_ID.endsWith(".dev")) RelayEnvironment.DEV else RelayEnvironment.PRODUCTION
