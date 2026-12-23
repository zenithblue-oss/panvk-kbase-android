/* Host self-check of device/perf-stats.h.
 * build and run: gcc -O2 -Wall -o /tmp/pst tests/panprobe/perf_stats_test.c && /tmp/pst
 */
#undef NDEBUG
#include <assert.h>
#include "../../device/perf-stats.h"

int
main(void)
{
   static struct ps_samples s;
   char b[64];

   assert(ps_pct(&s, 50) < 0 && ps_low1_ms(&s) < 0); /* no samples */

   for (int i = 99; i >= 1; i--)
      ps_add(&s, i);
   ps_sort(&s);
   assert(ps_low1_ms(&s) < 0); /* 99 frames: too few for a 1 % low */
   assert(!strcmp(ps_fmt(b, ps_low1_ms(&s), "few"), "unavailable:few"));

   s.n = 0;
   for (int i = 200; i >= 1; i--) /* 1..200, slowest 1 % = 199 and 200 */
      ps_add(&s, i);
   ps_sort(&s);
   assert(ps_low1_ms(&s) == 199.5);
   assert(ps_pct(&s, 0) == 1 && ps_pct(&s, 50) == 101);
   assert(ps_pct(&s, 99) == 199 && ps_pct(&s, 100) == 200);
   assert(!strcmp(ps_fmt(b, 0, "x"), "0.000")); /* a measured 0 stays a 0 */

   s.n = PS_MAX;
   ps_add(&s, 1); /* full: dropped, not written past the end */
   assert(s.n == PS_MAX);

   /* Timestamps: 1000 ticks of 52 ns, plain and over the wrap of 36 bits. */
   assert(ps_ts_ms(5, 1005, 64, 52) == 0.052);
   assert(ps_ts_ms((1ull << 36) - 400, 600, 36, 52) == 0.052);
   assert(ps_ts_ms(~0ull - 399, 600, 64, 52) == 0.052);
   assert(ps_ts_ms(1005, 5, 64, 52) < 0 && ps_ts_ms(1005, 5, 36, 52) < 0);
   assert(ps_ts_ms(7, 7, 64, 52) < 0);
   assert(ps_ts_ms(5, 1005, 64, 0) < 0 && ps_ts_ms(5, 1005, 0, 52) < 0);
   assert(!strcmp(ps_ts_why(64, 0), "timestamp_period_0"));
   assert(!strcmp(ps_ts_why(0, 52), "no_timestamp_queue"));
   assert(!strcmp(ps_ts_why(64, 52), "bad_timestamps"));

   /* Slow waits: the same rate gives no hint, whatever the counts. */
   assert(!ps_more_slow(2, 2000, 12, 12000));
   assert(!ps_more_slow(0, 2000, 2, 2000)); /* too few to tell */
   assert(!ps_more_slow(0, 0, 50, 100));
   assert(ps_more_slow(0, 2000, 20, 6000));
   printf("PASS perf_stats\n");
   return 0;
}
