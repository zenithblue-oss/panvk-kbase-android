#!/usr/bin/env python3
"""fbpatch.py in.dxbc out.dxbc: residency feedback for compilers without the tiled resource status argument.

vkd3d-compiler 1.19 cannot compile SampleLevel(..., status) and CheckAccessFullyMapped(status). The shaders write
`asuint(vt_fb.SampleLevel(s, uv, lod).x) != 0` with vt_fb at t1 instead. This script rewrites each
    sample_l rN.c, uv, t1, s, lod
to what fxc emits for the real thing:
    sample_l_s null, rN.c, uv, t1, s, lod
    check_access_fully_mapped rN.c, rN.c
and recomputes the container checksum. Files without a t1 sample are copied unchanged."""
import struct, sys, math

K = [int(abs(math.sin(i + 1)) * 2**32) & 0xffffffff for i in range(64)]
R = [7, 12, 17, 22] * 4 + [5, 9, 14, 20] * 4 + [4, 11, 16, 23] * 4 + [6, 10, 15, 21] * 4

def checksum(d):
    """MD5 with the DXBC padding: bit count first, (bits >> 2 | 1) last."""
    n = len(d) * 8
    full, rest = d[:len(d) & ~63], d[len(d) & ~63:]
    a, b = struct.pack('<I', n & 0xffffffff), struct.pack('<I', n >> 2 & 0xffffffff | 1)
    if len(rest) >= 56:
        full += (rest + b'\x80').ljust(64, b'\0') + a + bytes(56) + b
    else:
        full += a + (rest + b'\x80').ljust(56, b'\0') + b
    s = [0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476]
    for o in range(0, len(full), 64):
        m = struct.unpack_from('<16I', full, o)
        A, B, C, D = s
        for i in range(64):
            if i < 16: f, g = B & C | ~B & D, i
            elif i < 32: f, g = D & B | ~D & C, (5 * i + 1) % 16
            elif i < 48: f, g = B ^ C ^ D, (3 * i + 5) % 16
            else: f, g = C ^ (B | ~D & 0xffffffff), 7 * i % 16
            f = (f + A + K[i] + m[g]) & 0xffffffff
            A, D, C, B = D, C, B, (B + (f << R[i] | f >> 32 - R[i])) & 0xffffffff
        s = [(x + y) & 0xffffffff for x, y in zip(s, (A, B, C, D))]
    return struct.pack('<4I', *s)

def operand(t, i):
    """(type, first index, end) of the operand at token i."""
    k, e = t[i], i + 1
    x = k
    while x >> 31: x = t[e]; e += 1
    kind, dim = k >> 12 & 255, k >> 20 & 3
    if kind == 4: return kind, None, e + (4 if k & 3 == 2 else 1)
    assert k >> 22 & 511 == 0 or dim == 0, 'relative or 64-bit operand index'
    return kind, t[e] if dim else None, e + dim

def patch(t):
    """Rewrites the instruction tokens (after version and length)."""
    out, i, n = list(t[:2]), 2, 0
    while i < len(t):
        op, size = t[i] & 0x7ff, t[i] >> 24 & 0x7f
        if op == 53: size = t[i + 1]  # custom data
        ins = t[i:i + size]
        i += size
        if op == 0x48:  # sample_l
            e = 1
            x = ins[0]
            while x >> 31: x = ins[e]; e += 1
            _, _, uv = operand(ins, e)
            _, _, tex = operand(ins, uv)
            kind, reg, _ = operand(ins, tex)
            if (kind, reg) == (7, 1):
                dst = ins[e:uv]
                mask = dst[0] >> 4 & 15
                assert mask in (1, 2, 4, 8, 15) and dst[0] >> 12 & 255 == 0 and len(dst) == 2, 'unexpected destination'
                if mask == 15:  # the shader uses .x only
                    mask = 1
                    dst[0] = dst[0] & ~0xf0 | 0x10
                src = [0x0010000a | [1, 2, 4, 8].index(mask) << 4, dst[1]]
                out += [ins[0] & ~0x7f0007ff | 0xe4 | size + 1 << 24] + ins[1:e] + [0x0000d000] + ins[e:]
                out += [0xea | 5 << 24] + dst + src
                n += 1
                continue
        out += ins
    out[1] = len(out)
    return out, n

d = open(sys.argv[1], 'rb').read()
assert d[:4] == b'DXBC' and d[4:20] == checksum(d[20:]), 'bad container or checksum'
count = struct.unpack_from('<I', d, 28)[0]
chunks, n = [], 0
for o in struct.unpack_from('<%dI' % count, d, 32):
    tag, size = struct.unpack_from('<4sI', d, o)
    body = d[o + 8:o + 8 + size]
    if tag in (b'SHEX', b'SHDR'):
        t, n = patch(list(struct.unpack('<%dI' % (size // 4), body)))
        body = struct.pack('<%dI' % len(t), *t)
    chunks.append(struct.pack('<4sI', tag, len(body)) + body)
off, table = 32 + 4 * count, b''
for c in chunks:
    table += struct.pack('<I', off)
    off += len(c)
tail = struct.pack('<3I', 1, off, count) + table + b''.join(chunks)
open(sys.argv[2], 'wb').write(b'DXBC' + checksum(tail) + tail)
if n: print('%s: %d feedback samples' % (sys.argv[2].rsplit('/', 1)[-1], n), file=sys.stderr)
