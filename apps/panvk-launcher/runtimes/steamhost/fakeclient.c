// SPDX-License-Identifier: MIT
/* Only for test.py, never in the app: a library with the entries that steamhost.c uses, and invented answers.
 * FAKE_SHIFT: that many entries more in front. FAKE_RESULT: Steam refuses the sign-in with this EResult. FAKE_HANG: CreateGlobalUser waits. */
#include <windows.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define API __declspec(dllexport)
static int number(const char *n) { const char *v = getenv(n); return v ? atoi(v) : 0; }
static int on, told, kept;
static uint64_t token_id;
static int32_t result;
typedef struct { int32_t user, id; uint8_t *data; int32_t size; } callback;

static uint64_t nothing(void) { return 0; }
static void frame(void *o) { (void)o; }
static unsigned char has_kept(void *o, const char *n) { (void)o; return !strcmp(n, "test_account_1"); }
static unsigned char use_kept(void *o, const char *n, unsigned char b) { (void)o; (void)b; kept = !strcmp(n, "test_account_1"); return 1; }
static void set_token(void *o, const char *t, const char *n)
{
    (void)o;
    token_id = strncmp(t, "eyJ", 3) ? 7 : 1234567890123456789ull; /* the host's own invented token */
    kept = !strcmp(n, "test_account_1") && !strcmp(t, "INVENTED-TOKEN-0123456789");
}
static uint64_t get_token_id(void *o) { (void)o; return token_id; }

static void *user_table[80], *engine_table[80], *user_object = user_table, *engine_object = engine_table;
static void *get_user(void *o, int32_t u, int32_t p) { (void)o; return u == 1 && p == 2 ? &user_object : NULL; }

API void *CreateInterface(const char *n, int *r)
{
    int s = number("FAKE_SHIFT");
    (void)r;
    for (int i = 0; i < 80; i++) user_table[i] = engine_table[i] = (void *)nothing;
    engine_table[8] = (void *)get_user;
    engine_table[19] = (void *)frame;
    user_table[50 + s] = (void *)has_kept;
    user_table[51 + s] = (void *)use_kept;
    user_table[57 + s] = (void *)set_token;
    user_table[58 + s] = (void *)get_token_id;
    return strcmp(n, "CLIENTENGINE_INTERFACE_VERSION005") ? NULL : &engine_object;
}
API int32_t Steam_CreateGlobalUser(int32_t *pipe)
{
    int64_t (*v)(void) = (void *)GetProcAddress(GetModuleHandleA(NULL), "GetBootstrapperVersion");
    if (number("FAKE_HANG")) Sleep(INFINITE);
    *pipe = 2;
    return v && v() == 1797911173 ? 1 : 0;
}
API void Steam_LogOn(int32_t u, int32_t p, uint64_t id)
{
    (void)u; (void)p;
    result = number("FAKE_RESULT");
    on = kept && id == 76561197960265729ull && !result;
}
API void Steam_LogOff(int32_t u, int32_t p) { (void)u; (void)p; on = 0; }
API unsigned char Steam_BLoggedOn(int32_t u, int32_t p) { (void)u; (void)p; return on; }
API unsigned char Steam_BGetCallback(int32_t p, callback *c)
{
    (void)p;
    if (!result || told++) return 0;
    c->id = 102; c->data = (uint8_t *)&result; c->size = 4;
    return 1;
}
API void Steam_FreeLastCallback(int32_t p) { (void)p; }
