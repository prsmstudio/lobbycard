package tv.lobbycard

import android.text.Layout
import android.view.View.MeasureSpec
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingRowDeviceTest {
    @Test fun longListNameLeavesSpaceForMediaChoice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val density = context.resources.displayMetrics.density
            val name = "My very long list of favourite festival films and shows from around the world"
            val row = ChoiceRow(context, name, MediaFilter.entries, MediaFilter.SERIES, choiceSpaceDp = 86) { it.label }
            val width = (436 * density).toInt()
            val height = (48 * density).toInt()
            row.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            row.layout(0, 0, width, height)
            assertEquals(2, row.layout.lineCount)
            assertEquals(0, row.layout.getEllipsisCount(0))
            assertTrue(row.layout.height <= height)
            assertTrue(row.layout.ellipsizedWidth <= width - 86 * density)
            assertTrue(row.contentDescription.startsWith("$name, TV series"))
        }
    }

    @Test fun accountStatusAndChannelCountFitOnOneLine() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val density = context.resources.displayMetrics.density
            val width = (300 * density).toInt()
            val height = (39 * density).toInt()
            for ((title, status) in listOf("Simkl" to "Connected", "AnimeTV" to "0 of 3")) {
                val row = SettingRow(context).apply {
                    this.title = title
                    setChevron(true)
                    if (title == "Simkl") {
                        setIcon(R.drawable.service_simkl_color)
                        setConnected(true)
                        value = status
                    } else {
                        setIcon(0)
                        setValueBadge(status)
                    }
                }
                row.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                row.layout(0, 0, width, height)
                val value = (0 until row.childCount).map { row.getChildAt(it) }
                    .filterIsInstance<TextView>().single { it.text == status }
                assertEquals(1, value.layout.lineCount)
                assertTrue(Layout.getDesiredWidth(status, value.paint) <=
                    value.width - value.paddingLeft - value.paddingRight)
                if (title == "AnimeTV") {
                    assertTrue(value.paddingLeft > 0)
                    assertEquals(value.paddingLeft, value.paddingRight)
                }
                assertEquals("$title, $status", row.contentDescription)
            }
        }
    }
}
