package me.yetone.alma.markdown

import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.StandardTestDispatcher
import me.yetone.alma.design.LocalDark
import me.yetone.alma.design.Theme
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.node.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** A table on the whole screen draws its words itself (postmortem/595): it has to
 *  look like one made of a text a cell, and its words can still be picked. */
@RunWith(AndroidJUnit4::class)
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class FullTableTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())

    private val tables = mapOf(
        "sides" to "| Part | Before | After | Notes |\n| --- | ---: | :---: | --- |\n| Server | 47.3 ms | **3.1 ms** | read once |\n| Phone | 9 ms | 1 | `part.kt` |",
        "wraps" to "| 步骤 | 说明 | 用时 |\n| - | :-: | -: |\n| 更新 | 先把下载好的安装包校验一遍，再替换旧的版本，最后重新启动，整个过程里正在进行的对话都不会断开，也不会丢下没写完的内容 | 12 秒 |\n| 完成 | 好了 | about as long as the one before it, which nobody has ever timed with any care |",
        "marks" to "| **Bold** head | *slanted* | ~~gone~~ |\n| --- | --- | --- |\n| `code` in words | **bold `code`** 😀 | a\\|b |\n| 中文 and English | ⏺ dot | &lt;tag&gt; |",
        "links" to "| Name | Where | Why |\n| --- | ---: | :---: |\n| Docs | [the guide](notes/guide.md) | because |\n| plain | none | a `b` c |",
        "holes" to "| a | b | c |\n| --- | --- | --- |\n| 1 |\n| | 2 | |\n| x | y | z |",
        "long" to "| Part | Ms |\n| --- | ---: |\n" + (1..60).joinToString("\n") { "| row$it | $it.5 |" },
    )

    private class Bar : TextToolbar {
        var copy: (() -> Unit)? = null
        var all: (() -> Unit)? = null
        override var status = TextToolbarStatus.Hidden
        override fun hide() { status = TextToolbarStatus.Hidden }
        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
            copy = onCopyRequested; all = onSelectAllRequested; status = TextToolbarStatus.Shown
        }
        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?, onAutofillRequested: (() -> Unit)?) =
            showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, onSelectAllRequested)
    }

    private var name by mutableStateOf("sides")
    private var plain by mutableStateOf(true)
    private var dark by mutableStateOf(false)
    private var scale by mutableStateOf(1f)
    private var size by mutableStateOf(DpSize(360.dp, 300.dp))
    private var round by mutableStateOf(0)
    private val down = ScrollState(0)
    private val across = ScrollState(0)
    private val bar = Bar()

    private fun table(n: Node): TableBlock? {
        if (n is TableBlock) return n
        var c = n.firstChild
        while (c != null) { table(c)?.let { return it }; c = c.next }
        return null
    }

    @Before fun focus() = rule.waitUntil(5_000) { rule.runOnUiThread { rule.activity.hasWindowFocus() } }

    private fun page() {
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDark provides dark, LocalDensity provides Density(d.density, scale), LocalTextToolbar provides bar) {
                key(round) {
                    val rows = extractTableRows(table(MdCache.doc(tables.getValue(name)))!!)
                    Box(Modifier.padding(top = 60.dp)) {
                        BoxWithConstraints(Modifier.size(size).testTag("page").background(Theme.Surface.background)) {
                            val room = constraints.maxWidth
                            val high = constraints.maxHeight
                            Box(Modifier.verticalScroll(down).horizontalScroll(across)) {
                                FullTableGrid(rows, rows.maxOf { it.size }, room, high, down, across, plain)
                            }
                        }
                    }
                }
            }
        }
        drawn()
    }

    /** Laid out away from the main thread, then the words to pick from, a row a frame. */
    private fun drawn() {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(first(), substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    private fun first() = extractTableRows(table(MdCache.doc(tables.getValue(name)))!!)[0][0].let { wordsOnly(it, androidx.compose.ui.graphics.Color.Unspecified)!!.text }

    private fun shot(asWords: Boolean): Bitmap {
        rule.runOnIdle { plain = asWords; round++ }
        drawn()
        return rule.onNodeWithTag("page").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun differ(a: Bitmap, b: Bitmap): Int {
        assertEquals(a.width to a.height, b.width to b.height)
        val p = IntArray(a.width * a.height); val q = IntArray(p.size)
        a.getPixels(p, 0, a.width, 0, 0, a.width, a.height); b.getPixels(q, 0, a.width, 0, 0, a.width, a.height)
        return p.indices.count { i -> (0..16 step 8).any { s -> abs((p[i] shr s and 255) - (q[i] shr s and 255)) > 24 } }
    }

    private fun clip() = rule.runOnUiThread { rule.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }!!
    private fun cell(text: String) = rule.onAllNodesWithText(text, substring = true).onFirst()

    @Test fun looksLikeATextACell() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("fulltable-shots")!!
        page()
        val wrong = ArrayList<String>()
        for (n in tables.keys) for (night in listOf(false, true)) for ((s, w) in listOf(1f to 360, 1.3f to 360, 1f to 700)) {
            rule.runOnIdle { name = n; dark = night; scale = s; size = DpSize(w.dp.coerceAtMost(390.dp), if (w > 390) 200.dp else 300.dp) }
            rule.runOnIdle { down.dispatchRawDelta(-1e6f); across.dispatchRawDelta(-1e6f) }
            for (moved in listOf(false, true)) {
                if (moved) rule.runOnIdle { down.dispatchRawDelta(333f); across.dispatchRawDelta(111f) }
                val old = shot(false); val at = down.value to across.value
                val new = shot(true)
                assertEquals(at, down.value to across.value)
                val off = differ(old, new)
                if (off != 0) wrong += "$n dark=$night scale=$s wide=$w moved=$moved: $off"
                if (off != 0) for ((k, b) in listOf("old" to old, "new" to new)) File(dir, "$n-$night-$s-$w-$moved-$k.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The phone turns with the table on it: its columns take the new width. */
    @Test fun aTurnedPageIsLaidOutAnew() {
        for (n in listOf("sides", "wraps", "links")) {
            name = n
            if (n == "sides") page() else { rule.runOnIdle { round++ }; drawn() }
            rule.runOnIdle { size = DpSize(250.dp, 380.dp) }
            rule.waitForIdle()
            rule.runOnIdle { size = DpSize(380.dp, 200.dp) }
            drawn()
            val turned = rule.onNodeWithTag("page").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            assertEquals(n, 0, differ(shot(false), turned))
            rule.runOnIdle { plain = true }
        }
    }

    @Test fun aCopyAcrossCellsHasTabsBetweenThem() {
        name = "links"
        page()
        val from = cell("Docs"); val to = cell("because")
        val a = from.getUnclippedBoundsInRoot(); val b = to.getUnclippedBoundsInRoot()
        val px = rule.density.density
        from.performTouchInput { down(Offset(3f, height / 2f)); advanceEventTime(900); move() }
        rule.waitForIdle()
        val dx = (b.right - a.left).value * px; val dy = (b.top - a.top).value * px + 20f
        from.performTouchInput { for (i in 1..10) { moveTo(Offset(3f + (dx - 6f) * i / 10, height / 2f + (dy - height / 2f) * i / 10)); advanceEventTime(16) }; up() }
        rule.waitUntil(3_000) { bar.status == TextToolbarStatus.Shown && bar.copy != null }
        rule.runOnUiThread { bar.copy!!() }
        rule.waitForIdle()
        assertTrue(clip(), clip().startsWith("Docs\tthe guide\tbecause"))
    }

    @Test fun oneWordIsOneWordAndAllIsTheTable() {
        page()
        cell("Server").performTouchInput { longClick(Offset(20f, height / 2f)) }
        rule.waitUntil(3_000) { bar.all != null }
        rule.runOnUiThread { bar.copy!!(); bar.hide() }
        rule.waitForIdle()
        assertEquals("Server", clip())
        cell("Server").performTouchInput { longClick(Offset(20f, height / 2f)) }
        rule.waitUntil(3_000) { bar.all != null && bar.status == TextToolbarStatus.Shown }
        rule.runOnUiThread { bar.all!!(); bar.hide() }
        rule.waitUntil(3_000) { bar.status == TextToolbarStatus.Shown && bar.all == null }
        rule.runOnUiThread { bar.copy!!() }
        rule.waitForIdle()
        assertEquals(tableToTsv(extractTableRows(table(MdCache.doc(tables.getValue("sides")))!!)), clip())
    }

    /** The first row stays at the top, and only the rows by the page have words to pick. */
    @Test fun theHeaderStaysAndOnlyNearRowsAreThere() {
        name = "long"
        page()
        val top = cell("Part").getUnclippedBoundsInRoot().top
        assertEquals(0, rule.onAllNodesWithText("row60", substring = true).fetchSemanticsNodes().size)
        rule.runOnIdle { down.dispatchRawDelta(1e6f) }
        drawn()
        assertEquals(1, rule.onAllNodesWithText("row60", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("row20", substring = true).fetchSemanticsNodes().size)
        assertEquals(top.value, cell("Part").getUnclippedBoundsInRoot().top.value, 0.6f)
    }
}
