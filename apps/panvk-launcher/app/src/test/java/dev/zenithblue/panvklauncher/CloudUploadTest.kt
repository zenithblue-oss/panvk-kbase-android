// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class CloudUploadTest {
    /** The words on the page stay those of PanPlay 1.4.0. */
    @Test fun wordsOfTheSteps() {
        val p = UploadPathState("gofile")
        assertEquals("Uploading", p.status)
        assertEquals("Verifying", p.copy(step = UploadStep.VERIFYING).status)
        assertEquals("Done \u2713 verified", p.verified(null).status)
        assertEquals("Done (not verified, gofile)", p.copy(step = UploadStep.DONE, check = UploadCheck.NOT_VERIFIED).status)
        assertEquals("Skipped (not configured)", p.copy(step = UploadStep.SKIPPED).status)
        assertEquals("Too big for project storage", p.copy(step = UploadStep.TOO_BIG).status)
        assertEquals("Failed: no network", p.copy(step = UploadStep.FAILED, error = "no network").status)
        assertEquals("Failed: another size", p.verified("another size").status)
    }
}
