package app.hisaab.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records the code run on a cold start, through onboarding (without SMS), and across the main tabs.
 * Uses no real data: a fresh install with an empty database.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun startupAndTabs() = rule.collect(packageName = "app.hisaab", includeInStartupProfile = false) {
        pressHome()
        startActivityAndWait()

        // Onboarding appears only on the first run.
        listOf("Get started", "Continue", "Use without SMS", "Not now", "Go to Hisaab").forEach { label ->
            device.wait(Until.findObject(By.text(label)), 2_000)?.click()
        }
        device.wait(Until.hasObject(By.text("Activity")), 5_000)

        listOf("Activity", "Scan", "Home").forEach { tab ->
            device.findObject(By.text(tab))?.click()
            device.waitForIdle()
        }
        listOf("Insights", "Settings").forEach { page ->
            device.findObject(By.text("More"))?.click()
            device.wait(Until.findObject(By.text(page)), 2_000)?.click()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
        device.findObject(By.desc("Add transaction"))?.click()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }
}
