#!/usr/bin/env python3
"""dxpatch.py <name> <in.dxbc> <out.dxbc>: shader model 4 and 5 instructions that vkd3d-compiler 1.19 cannot compile.

The shaders call atomics on two buffers that do not exist, mark (u7) and mark2 (u6). This script puts the real
instruction in their place, removes the two declarations and recomputes the container checksum:
    InterlockedCompareExchange(mark[x], K, n, r)
        K = 1  bfrev r, x                       reversebits(x)
        K = 2  eval_sample_index r, x, n        EvaluateAttributeAtSample(x, n), x has to be a plain input
        K = 3  imm_atomic_alloc r, u<n>         the counter of AppendStructuredBuffer and IncrementCounter
        K = 4  imm_atomic_consume r, u<n>       the counter of ConsumeStructuredBuffer and DecrementCounter
        K = 5  mov r, vCoverage                 SV_Coverage as an input
        K = 6  mov r, vGSInstanceID             SV_GSInstanceID, with [instance(4)]
    InterlockedCompareExchange(mark2[a], b, c, r)
        msad r, a, b, c                         one component of msad4
By shader name: *_raw* turns the typed buffer u5 into a raw buffer (atomics on RWByteAddressBuffer), *_dge* turns
SV_Depth into SV_DepthGreaterEqual, *_lod* turns sample into lod (CalculateLevelOfDetail),
ps_sample_41 interpolates its inputs at the sample, *_shared* turns the structured buffer u5 into groupshared memory with 64 elements,
system values such as SV_SampleIndex get the interpolation mode constant, which vkd3d-compiler leaves out,
vs_clip gets SV_ClipDistance and SV_CullDistance for the outputs CLIPDIST and CULLDIST, and ps_iface becomes a shader
with an interface slot (dynamic linking).
The container and token code is the one of dx12/fl12-3d/fbpatch.py."""
import math, struct, sys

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

MOV, RET, LABEL, DCL_INPUT, DCL_OUTPUT, DCL_TEMPS, DCL_FLAGS = 0x36, 0x3e, 0x2c, 0x5f, 0x65, 0x68, 0x6a
CALL, DCL_FB, DCL_FT, DCL_IFACE, DCL_TYPED, DCL_RAW, CMP_EXCH = 0x78, 0x90, 0x91, 0x92, 0x9c, 0x9d, 0xb9
DCL_STRUCT, DCL_SHARED, DCL_OUTPUT_SIV, SHARED = 0x9e, 0xa0, 0x67, 0x1f
DCL_TOPOLOGY, DCL_MAXOUT, DCL_STREAM = 0x5c, 0x5e, 0x8f
UAV, DEPTH, DEPTH_GE, COVERAGE, GS_INSTANCE = 0x1e, 0x0c, 0x26, 0x23, 0x25

def operand(t, i):
    """(type, first index, end) of the operand at token i."""
    k, e = t[i], i + 1
    x = k
    while x >> 31: x = t[e]; e += 1
    kind, dim = k >> 12 & 255, k >> 20 & 3
    if kind == 4: return kind, t[e], e + (4 if k & 3 == 2 else 1)
    first = t[e] if dim and k >> 22 & 7 == 0 else None
    for d in range(dim):
        r = k >> 22 + 3 * d & 7
        assert r in (0, 2, 3), 'index representation'
        if r in (0, 3): e += 1
        if r in (2, 3): e = operand(t, e)[2]
    return kind, first, e

def ins(op, *t): return [op | (1 + len(t)) << 24, *t]
def uav(n): return [UAV << 12 | 1 << 20, n]

def patch(name, t, clip):
    """Rewrites the instruction tokens (after version and length)."""
    out, i, seen, n = list(t[:2]), 2, set(), 0
    while i < len(t):
        op, size = t[i] & 0x7ff, t[i] >> 24 & 0x7f
        if op == 53: size = t[i + 1]  # custom data
        c = list(t[i:i + size])
        i += size
        if op == DCL_TYPED:
            reg = operand(c, 1)[1]
            if reg in (6, 7): continue
            if reg == 5 and '_raw' in name: c = ins(DCL_RAW, *c[1:3])
        elif op == CMP_EXCH:
            a = operand(c, 1)[2]
            kind, reg, b = operand(c, a)
            if kind == UAV and reg in (6, 7):
                x = operand(c, b)[2]
                y = operand(c, x)[2]
                assert operand(c, y)[2] == len(c)
                dst, addr, cmp, val = c[1:a], c[b:x], c[x:y], c[y:]
                n += 1
                if reg == 6:
                    c = ins(0xd5, *dst, *addr, *cmp, *val)
                else:
                    assert operand(cmp, 0)[0] == 4, 'the kind of a mark has to be a constant'
                    k = operand(cmp, 0)[1]
                    if k == 1: c = ins(0x8d, *dst, *addr)
                    elif k == 2:
                        assert operand(addr, 0)[0] == 1, 'eval needs a plain input'
                        c = ins(0xcc, *dst, *addr, *val)
                    elif k in (3, 4): c = ins(0xb2 + k - 3, *dst, *uav(operand(val, 0)[1]))
                    elif k in (5, 6):
                        r = COVERAGE if k == 5 else GS_INSTANCE
                        seen.add(r)
                        c = ins(MOV, *dst, r << 12 | 0x00a)
                    else: raise SystemExit('unknown mark %d' % k)
        elif op == 0x62 and name == 'ps_sample_41': # dcl_input_ps: linear becomes linear sample
            c[0] = c[0] & ~(15 << 11) | 6 << 11
        elif op == 0x45 and '_lod' in name:
            c[0] = c[0] & ~0x7ff | 0x6c
        elif op == 0x63 and not c[0] >> 11 & 15: # dcl_input_ps_sgv
            c[0] |= 1 << 11
        elif op == DCL_OUTPUT and (c[2:] + [0])[0] << 4 | c[1] >> 4 & 15 in clip: # register and components
            c = ins(DCL_OUTPUT_SIV, *c[1:], clip[c[2] << 4 | c[1] >> 4 & 15])
        elif '_shared' in name:
            if op == DCL_STRUCT and operand(c, 1)[1] == 5: c = ins(DCL_SHARED, SHARED << 12 | 1 << 20, 5, c[3], 64)
            for j in range(1, len(c) - 1):
                if c[j] >> 12 & 255 == UAV and c[j] >> 20 == 1 and c[j + 1] == 5: c[j] = c[j] & ~0xff000 | SHARED << 12
        elif '_dge' in name:
            for j in range(1, len(c)):
                if c[j] & 0xfffff000 & ~0x80000000 == DEPTH << 12: c[j] = c[j] & 0xfff | DEPTH_GE << 12
        out += c
    if name == 'gs_so': # vkd3d-compiler declares all outputs after both streams, which gives them to the last stream
        decl, rest, j = {}, [], 2
        while j < len(out):
            size = out[j] >> 24 & 0x7f
            op = out[j] & 0x7ff
            if op in (DCL_TOPOLOGY, DCL_MAXOUT, DCL_STREAM, DCL_OUTPUT): decl.setdefault(op, []).append(out[j:j + size])
            else: rest.append((op, out[j:j + size]))
            j += size
        new = [t for s, o in zip(decl[DCL_STREAM], decl[DCL_OUTPUT]) for t in s + decl[DCL_TOPOLOGY][0] + o] + decl[DCL_MAXOUT][0]
        at = next(i for i, (op, _) in enumerate(rest) if op == DCL_TEMPS)
        out = out[:2] + [t for _, c in rest[:at] for t in c] + new + [t for _, c in rest[at:] for t in c]
    # declarations have to come first
    extra = []
    if COVERAGE in seen: extra += ins(DCL_INPUT, COVERAGE << 12 | 0x011)
    if GS_INSTANCE in seen: extra += ins(DCL_INPUT, GS_INSTANCE << 12 | 0x001) + ins(0xce, 4)
    j = 2
    while out[j] & 0x7ff == DCL_FLAGS: j += out[j] >> 24 & 0x7f
    out[j:j] = extra
    out[1] = len(out)
    return out, n

def interface_shader():
    """ps_5_0: one interface slot and the two classes ColorA and ColorB, whose only method writes r0."""
    def const(*v): return [0x00004e42 & ~0xfff | 0x002, *struct.unpack('<4I', struct.pack('<4f', *v))]
    r0, o0 = [0x001000f2, 0], [0x001020f2, 0]
    fb = lambda k: [0x11 << 12 | 1 << 20, k]
    t = [0x00000050, 0]
    t += ins(DCL_FLAGS | 1 << 11)
    t += ins(DCL_OUTPUT, *o0) + ins(DCL_TEMPS, 1)
    t += ins(DCL_FB, 0) + ins(DCL_FB, 1)
    t += ins(DCL_FT, 0, 1, 0) + ins(DCL_FT, 1, 1, 1)
    t += ins(DCL_IFACE, 0, 1, 1 << 16 | 2, 0, 1)
    t += ins(CALL, 0, 0x13 << 12 | 2 << 20, 0, 0)
    t += ins(MOV, *o0, 0x00100e46, 0) + ins(RET)
    t += ins(LABEL, *fb(0)) + ins(MOV, *r0, *const(1, 0.2, 0, 1)) + ins(RET)
    t += ins(LABEL, *fb(1)) + ins(MOV, *r0, *const(0, 0.6, 1, 1)) + ins(RET)
    t[1] = len(t)
    # class types: name, id, constant bytes, resources, samplers; slot: count, entries, type ids, table ids
    names, head = b'ColorA\0ColorB\0\0\0', 28
    types, slot = head + len(names), head + len(names) + 24
    ids = slot + 16
    d = struct.pack('<7I', 0, 2, 1, 1, 0x4e47534f, types, slot) + names
    d += struct.pack('<I4H', head, 0, 0, 0, 0) + struct.pack('<I4H', head + 7, 1, 0, 0, 0)
    d += struct.pack('<4I', 1, 2, ids, ids + 4) + struct.pack('<2H', 0, 1) + struct.pack('<2I', 0, 1)
    return t, d

def depth_ge(body):
    """The output signature with SV_Depth renamed; 24 bytes per element after a count and an offset."""
    body = bytearray(body)
    for k in range(struct.unpack_from('<I', body)[0]):
        o = struct.unpack_from('<I', body, 8 + 24 * k)[0]
        if bytes(body[o:body.index(0, o)]).lower() == b'sv_depth':
            struct.pack_into('<I', body, 8 + 24 * k, len(body))
            body += b'SV_DepthGreaterEqual\0\0\0\0'
    return bytes(body)

def clip_distances(body):
    """The output signature with the real names and system values, and {register << 4 | components: system value}."""
    body, regs = bytearray(body), {}
    for k in range(struct.unpack_from('<I', body)[0]):
        e = 8 + 24 * k
        o = struct.unpack_from('<I', body, e)[0]
        v = {b'CLIPDIST': 2, b'CULLDIST': 3}.get(bytes(body[o:body.index(0, o)]))
        if v:
            regs[struct.unpack_from('<I', body, e + 16)[0] << 4 | body[e + 20]] = v
            struct.pack_into('<I', body, e, len(body))
            struct.pack_into('<I', body, e + 8, v)
            body += (b'SV_ClipDistance' if v == 2 else b'SV_CullDistance') + b'\0'
    return bytes(body), regs

def main(name, src, dst):
    d = open(src, 'rb').read()
    assert d[:4] == b'DXBC' and d[4:20] == checksum(d[20:]), 'bad container or checksum'
    count = struct.unpack_from('<I', d, 28)[0]
    chunks, clip = [], {}
    for o in struct.unpack_from('<%dI' % count, d, 32):
        tag, size = struct.unpack_from('<4sI', d, o)
        body = d[o + 8:o + 8 + size]
        if tag in (b'SHEX', b'SHDR'):
            if name == 'ps_iface':
                t, table = interface_shader()
                chunks.append(struct.pack('<4sI', b'IFCE', len(table)) + table)
            else:
                t, _ = patch(name, list(struct.unpack('<%dI' % (size // 4), body)), clip)
            body = struct.pack('<%dI' % len(t), *t)
        elif tag == b'OSGN' and '_dge' in name:
            body = depth_ge(body)
        elif tag == b'OSGN':
            body, clip = clip_distances(body)
        chunks.append(struct.pack('<4sI', tag, len(body)) + body)
    count = len(chunks)
    off, table = 32 + 4 * count, b''
    for c in chunks:
        table += struct.pack('<I', off)
        off += len(c)
    tail = struct.pack('<3I', 1, off, count) + table + b''.join(chunks)
    open(dst, 'wb').write(b'DXBC' + checksum(tail) + tail)

main(*sys.argv[1:])
