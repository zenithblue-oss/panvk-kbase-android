package dev.zenithblue.panvklauncher

/** Reads the output of wineboot for what its exit code hides: it is 0 in both of these cases. */
class BootLog {
    /** Wine stopped waiting for its own setup after 5 minutes. */
    @Volatile var late = false
        private set
    /** A file could not be written, for example because the storage is full. */
    @Volatile var writeError = false
        private set

    fun add(line: String) {
        if ("boot event wait timed out" in line) late = true
        if (isWriteError(line)) writeError = true
    }

    companion object {
        fun isWriteError(line: String) = "failed to write to" in line
    }
}
