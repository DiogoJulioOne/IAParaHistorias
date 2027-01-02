package br.com.iaparahistorias

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Test

class UniverseNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext

    private fun waitFor(timeoutMs: Long = 5000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100)
        }
        assertTrue("condition not met within ${timeoutMs}ms", predicate())
    }

    private fun resumedActivities(): List<Activity> {
        var result: List<Activity> = emptyList()
        instrumentation.runOnMainSync {
            result = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).toList()
        }
        return result
    }

    private fun <T : Activity> resumedIs(type: Class<T>): Boolean =
        resumedActivities().any { type.isInstance(it) }

    private fun current(): Activity? = resumedActivities().lastOrNull()

    private fun text(view: View, id: Int): String =
        (view.findViewById<TextView>(id)).text.toString()

    private fun lines(view: View, id: Int): Int =
        view.findViewById<TextView>(id).let { it.layout?.lineCount ?: -1 }

    @Test fun selectionShowsBothUniverses() {
        val screen = instrumentation.startActivitySync(Intent(app, UniverseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        assertTrue(current() is UniverseActivity)
        val root = screen.findViewById<View>(R.id.root)
        assertEquals("LibraVelle", text(root, R.id.brand))
        assertEquals("Templum Sapientiae", text(root, R.id.templumTitle))
        assertEquals("Descubra novos mundos.", text(root, R.id.templumSubtitle))
        assertEquals("Regnum Imaginationis", text(root, R.id.regnumTitle))
        assertEquals("Dê vida à sua imaginação.", text(root, R.id.regnumSubtitle))
        // Latin titles fit without truncation or overflow on this device.
        assertTrue(lines(root, R.id.templumTitle) in 1..2)
        assertTrue(lines(root, R.id.regnumTitle) in 1..2)
        assertTrue(lines(root, R.id.templumSubtitle) in 1..2)
        assertTrue(lines(root, R.id.regnumSubtitle) in 1..2)
    }

    @Test fun regnumOpensStoriesAndBackReturns() {
        val universe = instrumentation.startActivitySync(Intent(app, UniverseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            universe.findViewById<View>(R.id.cardRegnum).performClick()
        }
        waitFor { resumedIs(MainActivity::class.java) }
        val stories = resumedActivities().firstOrNull { it is MainActivity }
        assertNotNull("expected MainActivity on top", stories)
        // Back returns to the universe selection.
        instrumentation.runOnMainSync {
            (stories as MainActivity).onBackPressedDispatcher.onBackPressed()
        }
        waitFor {
            resumedIs(UniverseActivity::class.java) && !resumedIs(MainActivity::class.java)
        }
    }

    @Test fun templumOpensMagicEntryAndReturns() {
        val universe = instrumentation.startActivitySync(Intent(app, UniverseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            universe.findViewById<View>(R.id.cardTemplum).performClick()
        }
        waitFor { resumedIs(MagicLibraryActivity::class.java) }
        val magic = resumedActivities().firstOrNull { it is MagicLibraryActivity }
        assertNotNull("expected MagicLibraryActivity on top", magic)
        instrumentation.runOnMainSync {
            magic!!.findViewById<View>(R.id.back).performClick()
        }
        waitFor {
            resumedIs(UniverseActivity::class.java) && !resumedIs(MagicLibraryActivity::class.java)
        }
    }

    @Test fun titlesFitOnSmallScreens() {
        val config = Configuration(app.resources.configuration).apply {
            screenWidthDp = 320
            screenHeightDp = 568
            smallestScreenWidthDp = 320
        }
        val context = app.createConfigurationContext(config)
        val view = android.view.LayoutInflater.from(context)
            .inflate(R.layout.universe, null) as ViewGroup
        val width = config.screenWidthDp * context.resources.displayMetrics.density.toInt()
        val height = (config.screenHeightDp * context.resources.displayMetrics.density).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
        instrumentation.waitForIdleSync()
        // maxLines caps display; lineCount reflects wrapped lines, so allow the
        // autosize floor to use up to 3 lines on very narrow screens.
        assertTrue(lines(view, R.id.templumTitle) in 1..3)
        assertTrue(lines(view, R.id.regnumTitle) in 1..3)
        assertTrue(lines(view, R.id.templumSubtitle) in 1..3)
        assertTrue(lines(view, R.id.regnumSubtitle) in 1..3)
        assertFalse(text(view, R.id.templumTitle).contains("…"))
        assertFalse(text(view, R.id.regnumTitle).contains("…"))
    }
}
