# SPDX-License-Identifier: MIT
"""Runs steamhost.exe in Wine with fakeclient.c in place of Valve's library. usage: test.py <out dir of build.sh>; WINEPREFIX must be a folder for tests."""
import os, subprocess, sys
OUT = os.path.realpath(sys.argv[1])
ID, NAME, TOKEN = "76561197960265729", "test_account_1", "INVENTED-TOKEN-0123456789"
assert os.environ["WINEPREFIX"]
open(f"{OUT}/Steam/package/steam_client_win64.manifest", "w").write('"win64"\n{\n\t"version"\t\t"1797911173"\n')
win = lambda p: "Z:" + p.replace("/", "\\")

def run(token=TOKEN, args=(), debug="-all", name=NAME, **env):
    p = subprocess.run(["wine", f"{OUT}/steamhost-x86_64.exe", win(OUT + "/Steam"), "3405340", win(OUT + "/fakegame.exe"), *args],
        input=f"{ID}\n{name}\n{token}\n".encode(), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=200, cwd="/",
        env={**os.environ, "WINEDEBUG": debug, **{k: str(v) for k, v in env.items()}})
    text = p.stdout.decode(errors="replace")
    for secret in (TOKEN, NAME, ID): assert secret not in text, "a secret is in the output"
    return [l.strip() for l in text.splitlines() if l.startswith(("STEAMHOST:", "GAME:"))], p.returncode

GAME = f"GAME: app=3405340 host=1 dll=1 stdin=0 dir={os.path.basename(OUT)}"
def ok(*a): return ["STEAMHOST: starting", "STEAMHOST: signing-in", "STEAMHOST: ready", " ".join([GAME, *a]), "STEAMHOST: ended"], 7
def bad(*states): return ["STEAMHOST: " + s for s in ("starting", *states)], 1
checks = {
    "token": (run(), ok()),
    "kept sign-in": (run(token=""), ok()),
    "arguments": (run(args=["-a", "b c", 'd"e']), ok("[-a]", "[b c]", '[d"e]')),
    "default debug output": (run(debug="fixme-all,+loaddll"), ok()),
    "small starter": (run(args=["child"]), (ok("[late]")[0], 0)),
    "nothing kept": (run(token="", name="other_account"), bad("sign-in")),
    "no account": (run(token="", name=""), bad("sign-in")),
    "refused": (run(FAKE_RESULT=5), bad("signing-in", "sign-in")),
    "other refusal": (run(FAKE_RESULT=50), bad("signing-in", "failed result-50")),
    "wrong token": (run(token="something-else"), bad("signing-in", "offline")),
    "moved entries, token": (run(FAKE_SHIFT=1), bad("failed check-3")),
    "moved entries, kept": (run(token="", FAKE_SHIFT=1), bad("failed check-3")),
    "memory dumps stay on": (run(FAKE_NO_LOCK=1), bad("failed check-5")),
    "library hangs": (run(FAKE_HANG=1), bad("failed timeout")),
}
for n, (got, want) in checks.items(): print("PASS" if got == want else "FAIL", n, "" if got == want else f"\n  got  {got}\n  want {want}")
sys.exit(any(g != w for g, w in checks.values()))
