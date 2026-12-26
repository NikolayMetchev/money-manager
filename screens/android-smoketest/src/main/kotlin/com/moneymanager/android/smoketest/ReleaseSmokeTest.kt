package com.moneymanager.android.smoketest

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

private const val APP_PACKAGE = "com.moneymanager.v2"
private const val APP_ACTIVITY = "$APP_PACKAGE/com.moneymanager.screens.android.MainActivity"
private const val TIMEOUT_MILLIS = 60_000L
private const val POLL_MILLIS = 2_000L

/**
 * Walks first run on the minified release app: making a database exercises SQLite, SQLDelight and the engine, then each
 * place on the bar at the foot of a phone gets opened once.
 */
class ReleaseSmokeTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Before
    fun launchFreshApp() {
        // A clean slate so the first-run screen always appears, whatever a previous run left behind.
        device.executeShellCommand("pm clear $APP_PACKAGE")
        device.executeShellCommand("logcat -b crash -c")
        device.executeShellCommand("am start -W -n $APP_ACTIVITY")
    }

    @After
    fun stopApp() {
        device.executeShellCommand("am force-stop $APP_PACKAGE")
    }

    @Test
    fun firstRunReachesAndNavigatesTheMainScreens() {
        waitFor("Start a new database")
        tap("Start")
        tap("Skip setup")
        for (place in listOf("Transactions", "Pay", "To do", "Accounts")) {
            tap(place)
            // Every name stays on the bar, so only its selected state shows the tap landed.
            if (!device.wait(Until.hasObject(By.selected(true).hasDescendant(By.text(place))), TIMEOUT_MILLIS)) {
                assertAppAlive("after opening $place")
                failShowingScreen("Tapping \"$place\" never selected it")
            }
            assertAppAlive("after opening $place")
        }
    }

    private fun waitFor(text: String) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (System.currentTimeMillis() < deadline) {
            if (device.wait(Until.hasObject(By.text(text)), POLL_MILLIS)) return
            dismissSystemAnrDialog()
        }
        assertAppAlive("while waiting for \"$text\"")
        failShowingScreen("\"$text\" never appeared on screen")
    }

    private fun failShowingScreen(message: String): Nothing {
        val hierarchy = ByteArrayOutputStream().also(device::dumpWindowHierarchy).toString()
        throw AssertionError("$message. Window hierarchy:\n$hierarchy")
    }

    // A freshly booted emulator often shows "Process system isn't responding" over the app.
    private fun dismissSystemAnrDialog() {
        if (device.hasObject(By.textContains("isn't responding"))) {
            device.findObject(By.text("Wait"))?.click()
        }
    }

    private fun tap(text: String) {
        waitFor(text)
        device.findObject(By.text(text)).click()
    }

    private fun assertAppAlive(context: String) {
        val crashes = device.executeShellCommand("logcat -d -b crash")
        if ("Process: $APP_PACKAGE" in crashes) fail("The app crashed $context:\n$crashes")
        assertTrue("The app is no longer running $context", device.executeShellCommand("pidof $APP_PACKAGE").isNotBlank())
    }
}
