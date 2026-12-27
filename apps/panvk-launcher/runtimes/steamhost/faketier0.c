// SPDX-License-Identifier: MIT
/* Only for test.py, never in the app. FAKE_NO_LOCK: the switch for memory dumps does not work. */
#include <stdlib.h>
__declspec(dllexport) unsigned char BGetMiniDumpLock(void) { return !getenv("FAKE_NO_LOCK"); }
