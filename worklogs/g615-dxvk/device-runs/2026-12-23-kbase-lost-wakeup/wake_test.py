#!/usr/bin/env python3
"""Host test of kbase_kmod_csf_wait_event_seq(): an eventfd has the kbase semantics (level-triggered poll, one counter,
read() clears it, every poller is woken and checks again). Usage: wake_test.py <patched kbase_kmod.c> <mesa src dir>"""
import re, subprocess, sys, tempfile, os
src = open(sys.argv[1]).read()
v2 = "kbase_kmod_csf_read_event(struct" in src
fn = "".join(re.search(r"static int\n" + f + r"\([^;]*?\n{.*?\n}\n", src, re.S)[0] for f in (["kbase_kmod_csf_read_event"] if v2 else []) + ["kbase_kmod_csf_wait_event_seq"])
c = r"""
#define _GNU_SOURCE
#include <errno.h>
#include <limits.h>
#include <poll.h>
#include <pthread.h>
#include <sched.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/eventfd.h>
#include <time.h>
#include <unistd.h>
#include "util/futex.h"
#include "util/macros.h"
#include "util/simple_mtx.h"
#include "util/u_atomic.h"
struct pan_kmod_dev { int fd; };
struct base_csf_notification { uint64_t v; };
static int kbase_log_csf_notification(struct pan_kmod_dev *dev, const struct base_csf_notification *e) { return 0; }
struct kbase_kmod_dev { struct pan_kmod_dev base; uint32_t csf_event_seq; struct { simple_mtx_t lock; uint32_t seq, pollers; int64_t pending_ns; } csf_event; };
static int64_t os_time_get_nano(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1000000000ll + t.tv_nsec; }
static int kbase_kmod_csf_wait_event_raw(struct pan_kmod_dev *dev, int64_t ns) {
   struct pollfd p = {.fd = dev->fd, .events = POLLIN};
   struct timespec ts = {ns / 1000000000, ns % 1000000000};
   uint64_t v;
   if (ppoll(&p, 1, &ts, NULL) > 0 && read(dev->fd, &v, 8) < 0 && errno != EAGAIN) abort();
   return 0;
}
""" + fn + ("#define SEQ kd.csf_event.seq\n#define STUCK kd.csf_event.pollers = 1\n" if v2 else "#define SEQ kd.csf_event_seq\n#define STUCK kd.csf_event_seq = 1\n") + r"""
#define N 3
static struct kbase_kmod_dev kd;
static uint64_t done, ack[N];
static int64_t done_ns, lat_ns, lat_n;
static uint32_t slow, slow_done, waits;
static bool fix, stop;
static void *waiter(void *arg) { /* wait for each job in turn, like kbase_subqueue_wait_seqno() */
   int i = (intptr_t)arg;
   while (!p_atomic_read(&stop)) {
      uint64_t t = ack[i] + 1;
      while (1) {
         uint32_t seq = p_atomic_read(&SEQ);
         if (__atomic_load_n(&done, __ATOMIC_ACQUIRE) >= t || p_atomic_read(&stop)) break;
         int64_t t0 = os_time_get_nano();
         if (fix) kbase_kmod_csf_wait_event_seq(&kd.base, seq, 20000000); else kbase_kmod_csf_wait_event_raw(&kd.base, 20000000);
         p_atomic_inc(&waits);
         if (os_time_get_nano() - t0 >= 20000000) {
            p_atomic_inc(&slow);
            if (__atomic_load_n(&done, __ATOMIC_ACQUIRE) >= t) p_atomic_inc(&slow_done);
         }
      }
      int64_t l = os_time_get_nano() - done_ns; /* lost wakeups are counted above, not here */
      if (l < 10000000 && !p_atomic_read(&stop)) { p_atomic_add(&lat_ns, l); p_atomic_inc(&lat_n); }
      __atomic_store_n(&ack[i], t, __ATOMIC_RELEASE);
   }
   return NULL;
}
int main(int argc, char **argv) {
   fix = atoi(argv[1]); bool stuck = atoi(argv[2]);
   kd.base.fd = eventfd(0, EFD_NONBLOCK);
   if (stuck) STUCK; /* a waiting thread was killed */
   pthread_t th[N];
   for (intptr_t i = 0; i < N; i++) pthread_create(&th[i], NULL, waiter, (void *)i);
   int64_t end = os_time_get_nano() + 4000000000ll;
   uint64_t jobs = 0; unsigned r = 1;
   while (os_time_get_nano() < end) { /* the GPU: one job at a time, the next one only after all threads saw the last */
      for (int i = 0; i < N; i++)
         while (__atomic_load_n(&ack[i], __ATOMIC_ACQUIRE) < done) sched_yield();
      usleep(200 + rand_r(&r) % 400);
      done_ns = os_time_get_nano();
      __atomic_store_n(&done, ++jobs, __ATOMIC_RELEASE);
      uint64_t one = 1;
      if (write(kd.base.fd, &one, 8) != 8) abort();
   }
   p_atomic_set(&stop, true);
   for (int i = 0; i < N; i++) pthread_join(th[i], NULL);
   printf("fix=%d stuck=%d jobs=%llu waits=%u full_slices=%u already_done=%u latency_us=%.1f\n", fix, stuck, (unsigned long long)jobs, waits, slow, slow_done, lat_ns / 1e3 / MAX2(lat_n, 1));
   return 0;
}
"""
d = tempfile.mkdtemp(dir=os.path.dirname(os.path.abspath(__file__)))
open(d + "/t.c", "w").write(c)
m = sys.argv[2]
subprocess.run(["gcc", "-O2", "-Wall", "-Wno-unused-function", "-DHAVE_LINUX_FUTEX_H", "-DHAVE_ENDIAN_H", "-DHAVE_PTHREAD", "-DHAVE_STRUCT_TIMESPEC", "-DHAVE_TIMESPEC_GET", "-DUSE_GCC_ATOMIC_BUILTINS", "-DHAVE_FUNC_ATTRIBUTE_PACKED", "-DHAVE_FUNC_ATTRIBUTE_FORMAT", "-DHAVE___BUILTIN_EXPECT", "-DHAVE___BUILTIN_TYPES_COMPATIBLE_P", "-DHAVE___BUILTIN_UNREACHABLE", f"-I{m}/include", f"-I{m}/src",
                d + "/t.c", m + "/src/util/futex.c", "-lpthread", "-o", d + "/t"], check=True)
r = {}
for a in (("0", "0"), ("1", "0"), ("1", "1")):
    o = subprocess.run([d + "/t", *a], capture_output=True, text=True, timeout=30, check=True).stdout
    print(o.strip()); r[a] = int(re.search(r"already_done=(\d+)", o)[1]); j = int(re.search(r"jobs=(\d+)", o)[1]); assert j > 100
assert r["0", "0"] > 20, "the test does not reproduce the lost wakeup"
assert r["1", "0"] == 0, "wakeups still get lost"
print("PASS")
