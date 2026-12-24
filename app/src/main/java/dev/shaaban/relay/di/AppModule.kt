package dev.shaaban.relay.di

import dev.shaaban.relay.BleRadio
import dev.shaaban.relay.RelayCrypto
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.RelayNode
import dev.shaaban.relay.RelayRuntime
import dev.shaaban.relay.RelayStorage
import dev.shaaban.relay.bluetooth.AndroidBleRadio
import dev.shaaban.relay.handoff.HandoffNotifications
import dev.shaaban.relay.otp.OtpController
import dev.shaaban.relay.otp.OtpSettingsStore
import dev.shaaban.relay.otp.OtpTestNotification
import dev.shaaban.relay.platform.AndroidCrypto
import dev.shaaban.relay.platform.FileLog
import dev.shaaban.relay.platform.PhoneClipboard
import dev.shaaban.relay.platform.ProtectedStorage
import dev.shaaban.relay.settings.RelaySettings
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module

val appModule = module {
    // Platform implementations of the shared module's interfaces.
    singleOf(::FileLog) bind RelayLog::class
    singleOf(::AndroidCrypto) bind RelayCrypto::class
    singleOf(::ProtectedStorage) bind RelayStorage::class
    singleOf(::AndroidBleRadio) bind BleRadio::class

    singleOf(::RelaySettings)
    singleOf(::PhoneClipboard)
    singleOf(::HandoffNotifications)

    singleOf(::RelayRuntime)
    single<RelayNode> { get<RelayRuntime>().node }

    singleOf(::OtpSettingsStore)
    singleOf(::OtpTestNotification)
    singleOf(::OtpController)
}
