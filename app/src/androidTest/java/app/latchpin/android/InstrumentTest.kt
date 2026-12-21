package app.latchpin.android

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Resource checks use synthetic canvases and never launch the monitoring service. */
class InstrumentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun noDownloadableEmojiFontAtStartup() {
        val provider = context.packageManager.resolveContentProvider(
            context.packageName + ".androidx-startup", android.content.pm.PackageManager.GET_META_DATA
        )
        assertFalse("AndroidX must not request a downloadable emoji font on launch",
            provider?.metaData?.containsKey("androidx.emoji2.text.EmojiCompatInitializer") == true)
    }

    @Test fun bundledFontsAndNotices() {
        for ((resource, weight) in listOf(R.font.space_grotesk_regular to 400,
            R.font.space_grotesk_medium to 500, R.font.space_grotesk_semibold to 600,
            R.font.jetbrains_mono_regular to 400, R.font.jetbrains_mono_medium to 500)) {
            assertEquals(weight, context.resources.getFont(resource).weight)
        }
        for (family in listOf("SpaceGrotesk", "JetBrainsMono")) {
            context.assets.open("licenses/OFL-$family.txt").bufferedReader().use {
                assertTrue(it.readText().contains("SIL OPEN FONT LICENSE Version 1.1"))
            }
        }
    }

    @Test fun adaptiveIconAndNotificationHaveDistinctLayers() {
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = context.getDrawable(id) as AdaptiveIconDrawable
            assertEquals("Latchpin", context.applicationInfo.loadLabel(context.packageManager))
            assertNotNull(icon.foreground)
            assertNotNull(icon.background)
            assertNotNull(icon.monochrome)
        }
        val glyph = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val icon = context.getDrawable(R.drawable.ic_stat_latchpin)!!
        icon.setBounds(0, 0, 96, 96)
        icon.draw(Canvas(glyph))
        assertEquals(Color.TRANSPARENT, glyph.getPixel(0, 0))
        assertTrue((0 until 96).any { glyph.getPixel(it, 51) == Color.WHITE })
    }

    @Test fun claspConnectsOnlyWhileRunning() {
        fun draw(id: Int): Bitmap {
            val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val icon = context.getDrawable(id)!!
            icon.setBounds(0, 0, 96, 96)
            icon.draw(Canvas(image))
            return image
        }
        val off = draw(R.drawable.ic_lp_state_off)
        val on = draw(R.drawable.ic_lp_state_on)
        assertFalse(off.sameAs(on))
        assertEquals(0, Color.alpha(off.getPixel(48, 48)))
        assertTrue(Color.alpha(on.getPixel(48, 48)) > 0)
    }

    @Test fun wordmarkUsesSystemPalette() {
        for ((night, signal) in listOf(Configuration.UI_MODE_NIGHT_YES to 0xFF5CC8E6.toInt(),
            Configuration.UI_MODE_NIGHT_NO to 0xFF12708C.toInt())) {
            val themed = context.createConfigurationContext(Configuration().apply { uiMode = night })
            val image = Bitmap.createBitmap(688, 100, Bitmap.Config.ARGB_8888)
            val mark = themed.getDrawable(R.drawable.lp_wordmark)!!
            mark.setBounds(0, 0, 688, 100)
            mark.draw(Canvas(image))
            val pixels = (0 until 688).map { image.getPixel(it, 50) }
            assertTrue(signal in pixels)
            assertTrue(themed.getColor(R.color.lp_text) in pixels)
        }
    }
}
