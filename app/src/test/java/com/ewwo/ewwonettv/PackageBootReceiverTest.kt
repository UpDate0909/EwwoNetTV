package com.ewwo.ewwonettv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageBootReceiverTest {

    @Test
    fun autoStartHonorsManualStopOnBootAndSkipsPackageReplaced() {
        // Must NOT auto-start on MY_PACKAGE_REPLACED so APK upgrade never hijacks TV Ethernet.
        assertFalse(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_MY_PACKAGE_REPLACED, false))
        assertFalse(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_MY_PACKAGE_REPLACED, true))
        assertTrue(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_BOOT_COMPLETED, false))
        assertFalse(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_BOOT_COMPLETED, true))
        assertTrue(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_QUICKBOOT_POWERON, false))
        assertFalse(PackageBootReceiver.shouldAutoStart("android.intent.action.OTHER", false))
    }
}
