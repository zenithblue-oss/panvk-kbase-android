// SPDX-License-Identifier: MIT
/* Only for test.py: prints what a game gets from steamhost.exe. With "child" it starts itself again and ends at once, as a small starter does. */
#include <windows.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int main(int argc, char **argv)
{
    char dll[MAX_PATH] = "", dir[MAX_PATH] = "";
    DWORD pid = 0, n = sizeof pid, m = sizeof dll;
    if (argc > 1 && !strcmp(argv[1], "child")) {
        STARTUPINFOA si = { .cb = sizeof si };
        PROCESS_INFORMATION pi;
        char line[MAX_PATH + 16];
        snprintf(line, sizeof line, "\"%s\" late", argv[0]);
        return !CreateProcessA(NULL, line, NULL, NULL, TRUE, 0, NULL, NULL, &si, &pi);
    }
    if (argc > 1 && !strcmp(argv[1], "late")) Sleep(1500);
    RegGetValueA(HKEY_CURRENT_USER, "Software\\Valve\\Steam\\ActiveProcess", "pid", RRF_RT_REG_DWORD, NULL, &pid, &n);
    RegGetValueA(HKEY_CURRENT_USER, "Software\\Valve\\Steam\\ActiveProcess", "SteamClientDll64", RRF_RT_REG_SZ, NULL, dll, &m);
    GetCurrentDirectoryA(sizeof dir, dir);
    HANDLE host = OpenProcess(SYNCHRONIZE, FALSE, pid);
    printf("GAME: app=%s host=%d dll=%d stdin=%d dir=%s", getenv("SteamAppId"), host && WaitForSingleObject(host, 0) == WAIT_TIMEOUT,
           GetFileAttributesA(dll) != INVALID_FILE_ATTRIBUTES, GetStdHandle(STD_INPUT_HANDLE) != NULL, strrchr(dir, '\\') + 1);
    for (int i = 1; i < argc; i++) printf(" [%s]", argv[i]);
    printf("\n");
    return 7;
}
