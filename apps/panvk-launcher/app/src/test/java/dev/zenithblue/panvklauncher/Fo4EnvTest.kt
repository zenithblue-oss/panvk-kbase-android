// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class Fo4EnvTest {
    @Test fun smallTexturesOnlyOnV11() {
        val all = mapOf(ContainerManager.FILE_READS to "1")
        val small = all + ("PANVK_BC_RAW_MIN" to "0")
        for (gpu in listOf("Mali-G615 MC6", "Mali-G615", "Mali-G715", "Immortalis-G715 MC11")) assertEquals(gpu, small, ContainerManager.fo4Env(gpu, null))
        for (gpu in listOf("", "Mali-G57 MC2", "Mali-G610 MC4", "Mali-G720-Immortalis MC12", "Adreno (TM) 740")) assertEquals(gpu, all, ContainerManager.fo4Env(gpu, null))
        assertEquals(small + ("PANVK_MEM_LOG" to "/x/mem-%p.txt"), ContainerManager.fo4Env("Mali-G615 MC6", "/x/mem-%p.txt"))
    }
}
