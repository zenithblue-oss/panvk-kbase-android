#!/usr/bin/env python3
import os
import pathlib
import subprocess
import sys
import tempfile

source = pathlib.Path(sys.argv[1])
text = (source / 'src/panfrost/vulkan/panvk_vX_cmd_meta.c').read_text()
start = text.index('static bool\nbc_decode_texel_enabled(void)')
function = text[start:text.index('\n}', start) + 2]
test = r'''
#include <assert.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#define p_atomic_read(p) __atomic_load_n(p, __ATOMIC_SEQ_CST)
#define p_atomic_set(p,v) __atomic_store_n(p,v,__ATOMIC_SEQ_CST)
static bool debug_get_bool_option(const char *name, bool fallback) {
   const char *value = getenv(name);
   return value ? strcmp(value, "0") != 0 : fallback;
}
FUNCTION
static void *run(void *arg) {
   bool expected = *(bool *)arg;
   for (unsigned i = 0; i < 100000; ++i)
      assert(bc_decode_texel_enabled() == expected);
   return NULL;
}
int main(int argc, char **argv) {
   assert(argc == 2);
   bool expected = strcmp(argv[1], "0") != 0;
   pthread_t threads[8];
   for (unsigned i = 0; i < 8; ++i)
      assert(pthread_create(&threads[i], NULL, run, &expected) == 0);
   for (unsigned i = 0; i < 8; ++i)
      assert(pthread_join(threads[i], NULL) == 0);
   return 0;
}
'''.replace('FUNCTION', function)
with tempfile.TemporaryDirectory(prefix='122f-check-') as directory:
    directory = pathlib.Path(directory)
    c = directory / 'check.c'
    c.write_text(test)
    executable = directory / 'check'
    subprocess.run(['cc', '-O2', '-pthread', '-Wall', '-Werror', str(c),
                    '-o', str(executable)], check=True)
    for mode in (None, '0', '1'):
        env = os.environ.copy()
        env.pop('PANVK_BC_DECODE_TEXEL', None)
        if mode is not None:
            env['PANVK_BC_DECODE_TEXEL'] = mode
        subprocess.run([str(executable), mode or '1'], env=env,
                       check=True, timeout=20)
        print(f'PASS actual BC option: mode={mode}, 8 threads, 800000 calls')
