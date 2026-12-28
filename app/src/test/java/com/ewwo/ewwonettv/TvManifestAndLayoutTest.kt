package com.ewwo.ewwonettv

import org.junit.Assert.assertEquals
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
    fun tvLayoutDefinesDeterministicDpadFocusOtaAndAttribution() {
        val layout = File("src/main/res/layout/activity_main.xml").readText()
        assertTrue(layout.contains("nextFocusDown=\"@id/btnRescan\""))
        assertTrue(layout.contains("nextFocusRight=\"@id/btnToggleYtDesync\""))
        assertTrue(layout.contains("btnCheckUpdate"))
        assertTrue(layout.contains("cardTvUpdate"))
        assertTrue(layout.contains("UpDate0909"))
        assertEquals("2.10.267", File("../VERSION").readText().trim())
    }
}
