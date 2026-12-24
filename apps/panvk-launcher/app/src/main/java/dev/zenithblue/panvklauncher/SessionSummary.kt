// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

/** How a run ended, in plain words. [bad]: a crash, or a start that failed. */
data class RunResult(val title: String, val detail: String = "", val bad: Boolean = false)

/** [started]: Wine ran. [exit]: null without an exit code. [checks]: see [BuiltinTests.checks]. [why]: what is known of a failed start. */
internal fun plainResult(started: Boolean, deviceLost: Boolean, stopped: Boolean, exit: Int?, checks: String = "", why: String = ""): RunResult = when {
    !started -> RunResult("Did not start", why.ifEmpty { "Wine was not started. The launcher log says why." }, bad = true)
    deviceLost -> RunResult("Crashed", "The graphics driver lost the GPU (VK_ERROR_DEVICE_LOST).", bad = true)
    stopped -> RunResult("Stopped by you")
    exit == null -> RunResult("Crashed", "The run broke off without an exit code.", bad = true)
    checks.isNotEmpty() && (exit == 0 || exit == 1 && checks.contains("failed", ignoreCase = true)) -> RunResult("Test finished", checks)
    exit == 0 -> RunResult("Ended normally")
    exit > 128 -> RunResult("Crashed", when (exit - 128) {
        4 -> "The program ran an instruction that this device does not have (SIGILL)."
        6 -> "The program stopped itself after an error (SIGABRT)."
        7, 11 -> "The program used memory that is not its own (${if (exit == 135) "SIGBUS" else "SIGSEGV"})."
        9 -> "Android or another program ended it (SIGKILL), often because the memory was full."
        else -> "Wine was ended by signal ${exit - 128}."
    }, bad = true)
    else -> RunResult("Ended with an error", "Exit code $exit", bad = true)
}
