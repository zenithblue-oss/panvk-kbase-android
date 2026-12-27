// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CloudUploadTest {
    init { englishTexts() }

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

    @Test fun reasonsOfAFailure() {
        assertEquals("Upload failed. Catbox: Timed out; Gofile: HTTP 502", UserMessage(R.string.upload_both_failed, Words(R.string.upload_error_timeout), "HTTP 502").text)
        assertEquals("File size exceeds 200 MB limit (201 MiB)", UserMessage(R.string.upload_error_too_large, size(201L shl 20)).text)
        val tooLarge = UserMessage(R.string.upload_error_too_large, size(201L shl 20))
        assertSame("with both languages, as a part of another message", tooLarge, uploadError(tooLarge))
        assertEquals(tooLarge.text, friendlyUploadError(tooLarge))
        assertEquals("the log line and the notice", UploadLogs.BIFROST_MSG, Lang.en(R.string.gpu_bifrost))
    }
}
