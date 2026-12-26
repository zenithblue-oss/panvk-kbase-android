// SPDX-License-Identifier: MIT
/*
 * Starts one game with Valve's own, unchanged client library and without Steam's window.
 *
 *   steamhost.exe <Steam's folder> <app id> <game.exe> [arguments of the game]
 *
 * Standard input has three lines: SteamID, account name, token. An empty token means: use the sign-in that Valve's library has
 * kept. Nothing of them is ever printed. The state goes to standard output as "STEAMHOST: <state> [reason]", see SteamHost.kt.
 *
 * Valve does not document this way. Exported functions are used by name. The few entries that have no name come from
 * OpenSteamworks (MIT, Copyright (c) 2024 Onni Kukkonen, https://github.com/OpenSteamClient/OpenSteamworks), made for a client of
 * April 2025; the list of m4dEngi/open-steamworks for one of September 2026 has the same positions. They are checked before the token
 * is used, and the program ends when an answer does not fit.
 * Ownership is checked by Valve's library and servers; nothing here answers for them.
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { ENGINE_GET_USER = 8, ENGINE_RUN_FRAME = 19 };                                  /* IClientEngine, version 005 */
enum { USER_HAS_KEPT = 49, USER_USE_KEPT = 50, USER_SET_TOKEN = 56, USER_TOKEN_ID = 57 }; /* IClientUser, counted from 0 */
enum { CONNECTED = 101, CONNECT_FAILURE = 102 };                                      /* callbacks of the public ISteamUser */
enum { START_MS = 120000, SIGN_IN_MS = 75000, END_MS = 8000 };

#define NO_TOKEN_ID UINT64_MAX
static const char FAKE_NAME[] = "panplay_invented_name";

typedef struct { void **vtable; } object;
typedef struct { int32_t user, id; uint8_t *data; int32_t size; } callback; /* CallbackMsg_t of the public SDK */

static char folder[MAX_PATH], logs[MAX_PATH + 8];
static int64_t version;
static HMODULE lib;
static volatile LONG64 deadline; /* 0: none */

static void state(const char *name, const char *reason, int number)
{
    char line[160];
    DWORD done;
    int n = snprintf(line, sizeof line, reason ? number ? "STEAMHOST: %s %s-%d\n" : "STEAMHOST: %s %s\n" : "STEAMHOST: %s\n", name, reason, number);
    WriteFile(GetStdHandle(STD_OUTPUT_HANDLE), line, n, &done, NULL);
}

/* No return through the library: it may be in any state. */
static void quit(const char *name, const char *reason, int number)
{
    state(name, reason, number);
    TerminateProcess(GetCurrentProcess(), 1);
}

static void within(int ms) { InterlockedExchange64(&deadline, ms ? (LONG64)GetTickCount64() + ms : 0); }

static DWORD WINAPI watch(void *ended)
{
    for (;; Sleep(250)) {
        LONG64 d = InterlockedCompareExchange64(&deadline, 0, 0);
        if (d && (LONG64)GetTickCount64() > d) {
            if (!*(volatile LONG *)ended) quit("failed", "timeout", 0);
            TerminateProcess(GetCurrentProcess(), 0); /* the game is over, only the library hangs */
        }
    }
}

static LONG WINAPI crashed(EXCEPTION_POINTERS *e) { (void)e; quit("failed", "crash", 0); return 0; }

/* ---- what Valve's library asks the program that has loaded it; the names are in OpenSteamworks.Native (MIT) ---- */
#define FOR_STEAM __declspec(dllexport)
FOR_STEAM int64_t GetBootstrapperVersion(void) { return version; }
FOR_STEAM unsigned SteamBootstrapper_GetEUniverse(void) { return 1; }
FOR_STEAM const char *SteamBootstrapper_GetInstallDir(void) { return folder; }
FOR_STEAM const char *SteamBootstrapper_GetLoggingDir(void) { return logs; }
FOR_STEAM const char *GetCurrentClientBeta(void) { return ""; }
FOR_STEAM int StartCheckingForUpdates(void) { return 0; }
FOR_STEAM void ClientUpdateRunFrame(void) {}
FOR_STEAM int IsClientUpdateAvailable(void) { return 0; }
FOR_STEAM int CanSetClientBeta(void) { return 0; }

/* The version that is really installed, from Valve's own list. */
static int64_t installed(void)
{
    static const char *names[] = { "steam_client_win64.manifest", "steam_client_win32.manifest" };
    for (int i = 0; i < 2; i++) {
        char path[MAX_PATH + 64], text[512];
        snprintf(path, sizeof path, "%s\\package\\%s", folder, names[i]);
        FILE *f = fopen(path, "rb");
        if (!f) continue;
        text[fread(text, 1, sizeof text - 1, f)] = 0;
        fclose(f);
        const char *v = strstr(text, "\"version\"");
        if (v && (v = strchr(v + 9, '"'))) return _strtoi64(v + 1, NULL, 10);
    }
    return 0;
}

static void *name(const char *n)
{
    void *p = (void *)GetProcAddress(lib, n);
    if (!p) quit("failed", n, 0);
    return p;
}

/* Entry [n] of an object of the library. It must lead into the library itself. */
static void *entry(void *o, int n)
{
    HMODULE m = NULL;
    if (o) GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT, (LPCWSTR)((object *)o)->vtable[n], &m);
    if (m != lib) quit("failed", "entry", n);
    return ((object *)o)->vtable[n];
}

/* The three lines of standard input. */
static HANDLE input_pipe;
static char input[8192], *line[3];
static void read_input(void)
{
    DWORD have = 0, n;
    int lines = 0;
    while (lines < 3 && have < sizeof input - 1 && ReadFile(input_pipe, input + have, sizeof input - 1 - have, &n, NULL) && n)
        for (DWORD end = have + n; have < end; have++)
            if (input[have] == '\n') lines++;
    CloseHandle(input_pipe);
    char *p = input;
    for (int i = 0; i < 3; i++) {
        line[i] = p;
        p = strchr(p, '\n');
        if (!p) { SecureZeroMemory(input, sizeof input); quit("failed", "input", 0); }
        *p++ = 0;
    }
}

static void put(HKEY k, const char *n, const char *v) { RegSetValueExA(k, n, 0, REG_SZ, (const BYTE *)v, (DWORD)strlen(v) + 1); }
static void put_number(HKEY k, const char *n, DWORD v) { RegSetValueExA(k, n, 0, REG_DWORD, (const BYTE *)&v, sizeof v); }

/* Where steam_api64.dll of a game finds the library and the process that has the session. */
static void announce(DWORD pid, uint64_t id)
{
    HKEY k;
    char path[MAX_PATH + 32];
    if (RegCreateKeyExA(HKEY_CURRENT_USER, "Software\\Valve\\Steam\\ActiveProcess", 0, NULL, 0, KEY_WRITE, NULL, &k, NULL)) return;
    put_number(k, "pid", pid);
    put_number(k, "ActiveUser", (DWORD)id);
    if (pid) {
        put(k, "Universe", "Public");
        snprintf(path, sizeof path, "%s\\steamclient.dll", folder);
        put(k, "SteamClientDll", path);
        snprintf(path, sizeof path, "%s\\steamclient64.dll", folder);
        put(k, "SteamClientDll64", path);
    }
    RegCloseKey(k);
}

/* The rest of our own command line after [skip] parts: what is left is the command line of the game. */
static wchar_t *rest(int skip)
{
    wchar_t *p = GetCommandLineW();
    while (skip--) {
        for (int quoted = 0; *p && (quoted || *p != ' '); p++) if (*p == '"') quoted = !quoted;
        while (*p == ' ') p++;
    }
    return p;
}

int wmain(int argc, wchar_t **argv)
{
    static LONG ended;
    int32_t pipe = 0, user;
    int code = 0;

    if (argc < 4 || !WideCharToMultiByte(CP_ACP, 0, argv[1], -1, folder, sizeof folder, NULL, NULL)) quit("failed", "arguments", 0);
    within(START_MS);
    CloseHandle(CreateThread(NULL, 0, watch, &ended, 0, NULL));
    SetUnhandledExceptionFilter(crashed);
    state("starting", NULL, 0);
    input_pipe = GetStdHandle(STD_INPUT_HANDLE); /* nothing that starts from here on gets it */
    SetHandleInformation(input_pipe, HANDLE_FLAG_INHERIT, 0);
    SetStdHandle(STD_INPUT_HANDLE, NULL);

    snprintf(logs, sizeof logs, "%s\\logs", folder);
    version = installed();
    SetEnvironmentVariableW(L"SteamAppId", argv[2]);
    SetEnvironmentVariableW(L"SteamGameId", argv[2]);
    SetCurrentDirectoryA(folder);
    SetDllDirectoryA(folder);
    char path[MAX_PATH + 32];
    /* Valve's library writes a memory dump at each failed check and waits until it is uploaded: 10 to 25 s each, and a token could be in it. */
    snprintf(path, sizeof path, "%s\\tier0_s64.dll", folder);
    lib = LoadLibraryExA(path, NULL, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (!lib) quit("failed", "library", (int)GetLastError());
    unsigned char (*lock_dumps)(void) = name("BGetMiniDumpLock");
    if (!lock_dumps()) quit("failed", "check", 5);
    snprintf(path, sizeof path, "%s\\steamclient64.dll", folder);
    lib = LoadLibraryExA(path, NULL, LOAD_WITH_ALTERED_SEARCH_PATH);
    if (!lib) quit("failed", "library", (int)GetLastError());

    void *(*create)(const char *, int *) = name("CreateInterface");
    int32_t (*global_user)(int32_t *) = name("Steam_CreateGlobalUser");
    void (*log_on)(int32_t, int32_t, uint64_t) = name("Steam_LogOn");
    void (*log_off)(int32_t, int32_t) = name("Steam_LogOff");
    unsigned char (*logged_on)(int32_t, int32_t) = name("Steam_BLoggedOn");
    unsigned char (*next)(int32_t, callback *) = name("Steam_BGetCallback");
    void (*done)(int32_t) = name("Steam_FreeLastCallback");

    void *engine = create("CLIENTENGINE_INTERFACE_VERSION005", NULL);
    if (!engine) quit("failed", "engine", 0);
    user = global_user(&pipe);
    if (!user || !pipe) quit("failed", "session", 0);
    void (*frame)(void *) = entry(engine, ENGINE_RUN_FRAME);
    void *(*get_user)(void *, int32_t, int32_t) = entry(engine, ENGINE_GET_USER);
    void *me = get_user(engine, user, pipe);
    unsigned char (*has_kept)(void *, const char *) = entry(me, USER_HAS_KEPT);
    if (logged_on(user, pipe)) quit("failed", "check", 1);
    if (has_kept(me, FAKE_NAME)) quit("failed", "check", 2);

    /* Only this entry answers so while there is no token: nothing has moved. Also without a token of ours, because the entry after
     * USER_USE_KEPT deletes a kept sign-in. */
    uint64_t (*token_id)(void *) = entry(me, USER_TOKEN_ID);
    if (token_id(me) != NO_TOKEN_ID) quit("failed", "check", 3);
    if (!lock_dumps()) quit("failed", "check", 4);
    read_input(); /* only now: the first dump can come before the switch works */
    uint64_t id = _strtoui64(line[0], NULL, 10);
    if (!id || !*line[1]) quit("sign-in", NULL, 0);
    if (*line[2]) {
        ((void (*)(void *, const char *, const char *))entry(me, USER_SET_TOKEN))(me, line[2], line[1]);
    } else {
        if (!has_kept(me, line[1])) quit("sign-in", NULL, 0);
        ((unsigned char (*)(void *, const char *, unsigned char))entry(me, USER_USE_KEPT))(me, line[1], 0);
    }
    SecureZeroMemory(input, sizeof input);

    state("signing-in", NULL, 0);
    log_on(user, pipe, id);
    for (ULONGLONG until = GetTickCount64() + SIGN_IN_MS; !logged_on(user, pipe); Sleep(10)) {
        callback c;
        frame(engine);
        while (next(pipe, &c)) {
            int32_t why = c.id == CONNECT_FAILURE && c.size >= 4 ? *(int32_t *)c.data : 0;
            done(pipe);
            switch (why) { /* EResult of the public SDK */
                case 0: case 2: case 3: case 16: case 20: case 35: case 48: case 84: break; /* the connection: the library tries again */
                case 5: case 6: case 15: case 18: case 26: case 27: case 34: case 43: case 63: case 65: case 85: quit("sign-in", NULL, 0);
                default: quit("failed", "result", why);
            }
        }
        if (GetTickCount64() > until) quit("offline", NULL, 0);
    }

    announce(GetCurrentProcessId(), id);
    STARTUPINFOW si = { .cb = sizeof si, .dwFlags = STARTF_USESTDHANDLES, .hStdOutput = GetStdHandle(STD_OUTPUT_HANDLE), .hStdError = GetStdHandle(STD_ERROR_HANDLE) };
    PROCESS_INFORMATION pi;
    wchar_t *dir = _wcsdup(argv[3]), *slash = wcsrchr(dir, L'\\');
    if (slash) *slash = 0;
    HANDLE job = CreateJobObjectW(NULL, NULL);
    state("ready", NULL, 0);
    SetDllDirectoryA(NULL);
    if (!CreateProcessW(argv[3], rest(3), NULL, NULL, TRUE, CREATE_SUSPENDED, NULL, slash ? dir : NULL, &si, &pi)) {
        int error = (int)GetLastError();
        announce(0, 0);
        quit("failed", "game", error);
    }
    BOOL grouped = AssignProcessToJobObject(job, pi.hProcess); /* also what a small starter starts */
    ResumeThread(pi.hThread);
    within(0);
    for (;;) {
        callback c;
        JOBOBJECT_BASIC_ACCOUNTING_INFORMATION a = { 0 };
        frame(engine);
        while (next(pipe, &c)) done(pipe);
        if (WaitForSingleObject(pi.hProcess, 30) == WAIT_TIMEOUT) continue;
        if (!grouped || !QueryInformationJobObject(job, JobObjectBasicAccountingInformation, &a, sizeof a, NULL) || !a.ActiveProcesses) break;
        Sleep(30);
    }
    GetExitCodeProcess(pi.hProcess, (DWORD *)&code);

    InterlockedExchange(&ended, 1);
    within(END_MS);
    state("ended", NULL, 0);
    announce(0, 0);
    log_off(user, pipe);
    for (int i = 0; i < 100; i++, Sleep(10)) frame(engine); /* the library writes its files and tells Valve */
    TerminateProcess(GetCurrentProcess(), code);
    return code;
}
