package com.lookie.oicon.contract

import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleContractTest {
    @Test
    fun targetPackagesAreExpected() {
        assertEquals(
            setOf(
                "com.android.launcher",
                "com.android.settings",
                "com.coloros.smartsidebar",
            ),
            ModuleContract.targetPackages,
        )
    }
}
