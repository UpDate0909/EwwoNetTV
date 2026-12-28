package com.ewwo.ewwonettv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageBootReceiverTest {

    @Test
    fun autoStartHonorsManualStopOnBootAndForcesOnUpgrade() {
        assertTrue(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_MY_PACKAGE_REPLACED, true))
        assertTrue(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_BOOT_COMPLETED, false))
        assertFalse(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_BOOT_COMPLETED, true))
        assertTrue(PackageBootReceiver.shouldAutoStart(PackageBootReceiver.ACTION_QUICKBOOT_POWERON, false))
        assertFalse(PackageBootReceiver.shouldAutoStart("android.intent.action.OTHER", false))
    }
}
