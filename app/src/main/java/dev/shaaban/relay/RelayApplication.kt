package dev.shaaban.relay

import android.app.Application
import dev.shaaban.relay.di.appModule
import dev.shaaban.relay.notifications.NotificationChannels
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class RelayApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationChannels.create(this)
        startKoin {
            androidContext(this@RelayApplication)
            modules(appModule)
        }
    }
}
