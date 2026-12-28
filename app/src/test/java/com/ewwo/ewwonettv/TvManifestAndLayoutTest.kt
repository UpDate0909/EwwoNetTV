package com.ewwo.ewwonettv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TvManifestAndLayoutTest {

    @Test
    fun manifestDeclaresLeanbackBannerOtaAndNonTouchscreen() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.software.leanback"))
        assertTrue(manifest.contains("android.hardware.touchscreen"))
        assertTrue(manifest.contains("android:required=\"false\""))
        assertTrue(manifest.contains("android.intent.category.LEANBACK_LAUNCHER"))
        assertTrue(manifest.contains("android:banner=\"@drawable/tv_banner\""))
        assertTrue(manifest.contains("android:screenOrientation=\"landscape\""))
        assertTrue(manifest.contains("REQUEST_INSTALL_PACKAGES"))
        assertTrue(manifest.contains("androidx.core.content.FileProvider"))
        assertTrue(File("src/main/res/drawable-xhdpi/tv_banner.png").isFile)
    }

    @Test
    fun tvLayoutIsCleanWithoutRemovedElementsOrInternalCounts() {
        val layout = File("src/main/res/layout/activity_main.xml").readText()
        assertFalse(layout.contains("btnLogs"))
        assertFalse(layout.contains("pillBrowser"))
        assertFalse(layout.contains("pillAI"))
        assertFalse(layout.contains("pillYouTube"))
        assertFalse(layout.contains("tvFooterAttribution"))
        assertFalse(layout.contains("/3"))
        assertTrue(layout.contains("btnCheckUpdate"))
        assertTrue(layout.contains("btnAbout"))
        assertTrue(layout.contains("cardTvUpdate"))
        assertTrue(layout.contains("nextFocusDown=\"@id/btnRescan\""))
        assertEquals("2.10.275", File("../VERSION").readText().trim())
        val mainActivity = File("src/main/java/com/ewwo/ewwonettv/MainActivity.kt").readText()
        assertTrue(mainActivity.contains("CoreBridge.toggleSetting(\"youtube\", applicationContext)"))
        assertFalse(mainActivity.contains("toggleSetting(\"youtube_desync\")"))
    }
}
