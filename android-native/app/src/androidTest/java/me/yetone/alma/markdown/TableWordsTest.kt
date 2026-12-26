package me.yetone.alma.markdown

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.yetone.alma.design.LocalDark
import me.yetone.alma.design.Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** A chat's table draws its plain cells' words itself (postmortem/579). It has
 *  to look like the one made of a text a cell, which selectable text still is. */
@RunWith(AndroidJUnit4::class)
class TableWordsTest {
    @get:Rule val rule = createComposeRule()

    private val tables = mapOf(
        "sides" to "| Part | Before | After | Notes |\n| --- | ---: | :---: | --- |\n| Server | 47.3 ms | **3.1 ms** | read once |\n| Phone | 9 ms | 1 | `part.kt` |",
        "wraps" to "| 步骤 | 说明 | 用时 |\n| - | :-: | -: |\n| 更新 | 先把下载好的安装包校验一遍，再替换旧的版本，最后重新启动，整个过程里正在进行的对话都不会断开 | 12 秒 |\n| 完成 | 好了 | about as long as the one before it, which nobody timed |",
        "marks" to "| **Bold** head | *slanted* | ~~gone~~ |\n| --- | --- | --- |\n| `code` in words | **bold `code`** 😀 | a\\|b |\n| 中文 and English | ⏺ dot | &lt;tag&gt; |",
        "links" to "| Name | Where |\n| --- | ---: |\n| Docs | [the guide](https://example.com/guide) |\n| plain | none |",
        "holes" to "| a | b | c |\n| --- | --- | --- |\n| 1 |\n| | 2 | |\n| x | y | z |",
    )

    private fun differ(a: Bitmap, b: Bitmap): Int {
        assertEquals(a.width to a.height, b.width to b.height)
        val p = IntArray(a.width * a.height); val q = IntArray(p.size)
        a.getPixels(p, 0, a.width, 0, 0, a.width, a.height); b.getPixels(q, 0, a.width, 0, 0, a.width, a.height)
        return p.indices.count { i -> (0..16 step 8).any { s -> abs((p[i] shr s and 255) - (q[i] shr s and 255)) > 24 } }
    }

    @Test fun looksLikeATextACell() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("table-shots")!!
        val name = mutableStateOf("sides"); val dark = mutableStateOf(false); val texts = mutableStateOf(true)
        val scale = mutableStateOf(1f); val round = mutableIntStateOf(0)
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDark provides dark.value, LocalMarkdownSelectable provides texts.value, LocalDensity provides Density(d.density, scale.value)) {
                key(round.intValue) { Box(Modifier.width(360.dp).background(Theme.Surface.background).padding(8.dp)) { MarkdownText(tables.getValue(name.value)) } }
            }
        }
        fun shot(asTexts: Boolean): Bitmap {
            rule.runOnIdle { texts.value = asTexts; round.intValue++ }
            rule.waitForIdle()
            return rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        }
        val wrong = ArrayList<String>()
        for (n in tables.keys) for (night in listOf(false, true)) for (s in listOf(1f, 1.3f)) {
            rule.runOnIdle { name.value = n; dark.value = night; scale.value = s }
            val old = shot(true); val new = shot(false)
            val off = if (old.width == new.width && old.height == new.height) differ(old, new) else -1
            if (off != 0) wrong += "$n dark=$night scale=$s: $off (${old.width}x${old.height}, ${new.width}x${new.height})"
            for ((k, b) in listOf("old" to old, "new" to new)) File(dir, "$n-${if (night) "dark" else "light"}-$s-$k.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** A row is read out as its cells, in order. */
    @Test fun aRowIsOneThingToRead() {
        rule.setContent { CompositionLocalProvider(LocalDark provides false, LocalMarkdownSelectable provides false) { Box(Modifier.width(300.dp)) { MarkdownText("| a | b |\n| - | - |\n| 1 | 2 |") } } }
        rule.onNodeWithText("a, b").assertExists()
        rule.onNodeWithText("1, 2").assertExists()
    }

    /** The same reply on the page twice (a chat and its preview): both are drawn, each in its own width. */
    @Test fun theSameTableInTwoPlaces() {
        val table = "| 步骤 | 说明 |\n| - | - |\n| 更新 | 先把下载好的安装包校验一遍，再替换旧的版本，最后重新启动，整个过程里都不会断开 |"
        rule.setContent {
            CompositionLocalProvider(LocalDark provides false, LocalMarkdownSelectable provides false) {
                Column { Box(Modifier.width(280.dp)) { MarkdownText(table) }; Box(Modifier.width(360.dp)) { MarkdownText(table) } }
            }
        }
        val rows = rule.onAllNodes(androidx.compose.ui.test.hasText("更新", substring = true))
        val narrow = rows[0].getUnclippedBoundsInRoot(); val wide = rows[1].getUnclippedBoundsInRoot()
        assertEquals(280f, (narrow.right - narrow.left).value, 3f)
        assertEquals(360f, (wide.right - wide.left).value, 3f)
        assertTrue("${narrow.bottom - narrow.top} ${wide.bottom - wide.top}", narrow.bottom - narrow.top > wide.bottom - wide.top)
    }
}
