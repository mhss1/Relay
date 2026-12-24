package dev.shaaban.relay.ui.main

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager

private const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
private const val LOCAL_NETWORK_SDK = 37

internal fun Context.isGranted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** Runtime permissions the connection needs. */
internal fun connectionPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK) add(LOCAL_NETWORK)
    add(Manifest.permission.BLUETOOTH_CONNECT)
    add(Manifest.permission.BLUETOOTH_ADVERTISE)
    add(Manifest.permission.POST_NOTIFICATIONS)
}

internal fun Context.notificationsEnabled() = getSystemService(NotificationManager::class.java).areNotificationsEnabled()

internal fun Context.batteryUnrestricted() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/** User-facing names of what Relay is still missing. */
internal fun Context.missingAccess(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= LOCAL_NETWORK_SDK && !isGranted(LOCAL_NETWORK)) add("Local network")
    if (!isGranted(Manifest.permission.BLUETOOTH_CONNECT) || !isGranted(Manifest.permission.BLUETOOTH_ADVERTISE)) add("Bluetooth")
    if (!isGranted(Manifest.permission.POST_NOTIFICATIONS) || !notificationsEnabled()) add("Notifications")
    if (!batteryUnrestricted()) add("Battery")
}
