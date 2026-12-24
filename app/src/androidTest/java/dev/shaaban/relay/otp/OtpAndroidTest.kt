package dev.shaaban.relay.otp

import android.app.Notification
import android.app.Person
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import dev.shaaban.relay.RelayLog
import dev.shaaban.relay.notifications.RelayNotificationListener
import dev.shaaban.relay.ui.otp.OtpActivity
import org.koin.core.context.GlobalContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OtpAndroidTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun expandedTextTakesPrecedenceAndDoesNotIncludeSummaryOrTitleNumbers() {
        val notification = Notification.Builder(context, "test").setContentTitle("Sender 123456")
            .setContentText("Verification code…")
            .setStyle(Notification.BigTextStyle().bigText("Your verification code is 654321. Do not share it."))
            .build()
        val content = RelayNotificationListener.extractNotificationText(notification)!!
        assertEquals("Sender 123456", content.title)
        assertEquals("Your verification code is 654321. Do not share it.", content.body)
        assertEquals("654321", OtpDetector().detect(content.body, content.title).code)
    }

    @Test fun messagingStyleOnlyUsesNewestMessage() {
        val person = Person.Builder().setName("Bank").build()
        val notification = Notification.Builder(context, "test")
            .setStyle(Notification.MessagingStyle(person)
                .addMessage("OTP: 111111", 1000, person)
                .addMessage("OTP: 222222", 2000, person))
            .build()
        val content = RelayNotificationListener.extractNotificationText(notification)!!
        assertEquals("OTP: 222222", content.body)
        assertEquals(2000L, content.messageTimestamp)
    }

    @Test fun settingsRoundTripPreservesAllowlistAndLiteralRegexRules() {
        val store = OtpSettingsStore(context, object : RelayLog { override fun write(message: String) = Unit })
        val previous = store.read()
        try {
            val settings = OtpSettings(enabled = true, packages = setOf("com.example.bank"), copyToPhone = false, deliverySeconds = 30,
                rules = OtpRules(sensitive = listOf(OtpPhrase("access token"), OtpPhrase("verif[a-z]{0,12}", true))))
            store.write(settings)
            assertEquals(settings, store.read())
            assertFalse("com.example.other" in store.read().packages)
        } finally { store.write(previous) }
    }

    @Test fun pipelineHonoursAllowlist() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val controller = GlobalContext.get().get<OtpController>()
        val previous = controller.settings
        val connected = controller.listenerConnected
        ActivityScenario.launch(OtpActivity::class.java).use {
            try {
                instrumentation.runOnMainSync {
                    controller.save(OtpSettings(enabled = true, packages = setOf("com.example.bank"), copyToPhone = false, sendToMac = false))
                    controller.connectionChanged(true)
                    controller.posted(OtpNotificationText("com.example.ignored", "Bank", "Your OTP is 111111", System.currentTimeMillis()))
                }
                Thread.sleep(500)
                instrumentation.runOnMainSync { assertEquals("", controller.lastResult) }

                instrumentation.runOnMainSync {
                    controller.posted(OtpNotificationText("com.example.bank", "Bank", "Your OTP is 222222", System.currentTimeMillis()))
                }
                withTimeout(10_000) { while (controller.lastResult != "Code detected") delay(50) }
            } finally {
                instrumentation.runOnMainSync {
                    controller.save(previous)
                    controller.connectionChanged(connected)
                }
            }
        }
    }
}
