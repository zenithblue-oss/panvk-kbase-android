/* All shaders of fl12_0_exec.c and fl12_1_exec.c; build_spv.sh compiles one section per -D into fl12_spv.h.
 * Bindings are shared by every pipeline (fl12_common.h set layout):
 *   0 combined image sampler, 1/5/6 storage images, 2 output SSBO, 3 input/sparse SSBO, 4 uniform texel buffer. */
#version 460
#ifdef RES
#extension GL_ARB_sparse_texture2 : require
#extension GL_EXT_spirv_intrinsics : require
#endif
#ifdef MINLOD
#extension GL_ARB_sparse_texture_clamp : require
#endif
#if defined(ROV) && !defined(NO_INTERLOCK)
#extension GL_ARB_fragment_shader_interlock : require
#endif

/* Same function as pat() in fl12_common.h. Every byte is nonzero, so 0 always means "not written". */
uint pat(uvec2 p, uint seed)
{
   uint h = (p.x * 73856093u) ^ (p.y * 19349663u) ^ (seed * 83492791u);
   h ^= h >> 13;
   h *= 0x5bd1e995u;
   h ^= h >> 15;
   return h | 0x01010101u;
}

#ifdef FILL /* storage image region = pat(texel, seed) */
layout(local_size_x = 8, local_size_y = 8) in;
layout(binding = 1, rgba8) uniform writeonly image2D img;
layout(push_constant) uniform P { ivec2 off, size; uint seed; };
void main()
{
   ivec2 p = ivec2(gl_GlobalInvocationID.xy);
   if (all(lessThan(p, size)))
      imageStore(img, off + p, unpackUnorm4x8(pat(uvec2(off + p), seed)));
}
#endif

#ifdef READ /* every texel of one mip: o[2i] = packed value, o[2i+1] = resident; WIDE: float r, g, b, then resident | alpha is 1 << 1 */
layout(local_size_x = 8, local_size_y = 8) in;
layout(binding = 0) uniform sampler2D tex;
layout(binding = 1, rgba8) uniform readonly image2D img;
layout(binding = 2) writeonly buffer O { uint o[]; };
/* mode 0 fetch, 1 storage image load, 2 sample at texel + frac */
layout(push_constant) uniform P { ivec2 size; int lod, mode; float frac; };
void main()
{
   ivec2 p = ivec2(gl_GlobalInvocationID.xy);
   if (any(greaterThanEqual(p, size)))
      return;
   vec4 v = vec4(0);
   bool r = true;
   vec2 uv = (vec2(p) + frac) / vec2(size);
#ifdef RES
   int code;
   if (mode == 0)
      code = sparseTexelFetchARB(tex, p, lod, v);
   else if (mode == 1)
      code = sparseImageLoadARB(img, p, v);
   else
      code = sparseTextureLodARB(tex, uv, float(lod), v);
   r = sparseTexelsResidentARB(code);
#else
   if (mode == 0)
      v = texelFetch(tex, p, lod);
   else if (mode == 1)
      v = imageLoad(img, p);
   else
      v = textureLod(tex, uv, float(lod));
#endif
#ifdef WIDE
   uint i = uint(p.y * size.x + p.x) * 4u;
   o[i] = floatBitsToUint(v.r);
   o[i + 1u] = floatBitsToUint(v.g);
   o[i + 2u] = floatBitsToUint(v.b);
   o[i + 3u] = uint(r) | uint(v.a == 1.0) << 1;
#else
   uint i = uint(p.y * size.x + p.x) * 2u;
   o[i] = packUnorm4x8(v);
   o[i + 1u] = uint(r);
#endif
}
#endif

#ifdef BUF /* mode 0: store pat(); 1: SSBO load; 2: texel buffer fetch (with feedback when RES) */
layout(local_size_x = 64) in;
layout(binding = 2) writeonly buffer O { uint o[]; };
layout(binding = 3) buffer S { uint s[]; };
layout(binding = 4) uniform utextureBuffer tb;
layout(push_constant) uniform P { uint mode, first, count, seed; };
#ifdef RES
struct SparseTexel { int code; uvec4 v; };
/* OpImageSparseFetch on Dim Buffer (what vkd3d-proton emits); GL_ARB_sparse_texture2 has no buffer overload. */
spirv_instruction(capabilities = [41], id = 313) SparseTexel sparse_fetch(utextureBuffer t, int c);
#endif
void main()
{
   uint i = gl_GlobalInvocationID.x, e = first + i;
   if (i >= count)
      return;
   if (mode == 0u) {
      s[e] = pat(uvec2(e, 7u), seed);
      return;
   }
   uint v, r = 1u;
   if (mode == 1u) {
      v = s[e];
   } else {
#ifdef RES
      SparseTexel t = sparse_fetch(tb, int(e));
      v = t.v.x;
      r = uint(sparseTexelsResidentARB(t.code));
#else
      v = texelFetch(tb, int(e)).x;
#endif
   }
   o[i * 2u] = v;
   o[i * 2u + 1u] = r;
}
#endif

#ifdef FULL_VS
void main() { gl_Position = vec4(gl_VertexIndex == 1 ? 3 : -1, gl_VertexIndex == 2 ? 3 : -1, 0, 1); }
#endif

#ifdef PAT_FS
layout(location = 0) out vec4 c;
layout(push_constant) uniform P { ivec2 off, size; uint seed; };
void main() { c = unpackUnorm4x8(pat(uvec2(gl_FragCoord.xy), seed)); }
#endif

#ifdef DEPTH_VS
layout(push_constant) uniform P { float z; uint draw; };
void main() { gl_Position = vec4(gl_VertexIndex == 1 ? 3 : -1, gl_VertexIndex == 2 ? 3 : -1, z, 1); }
#endif
#ifdef COUNT_FS /* counts its runs per draw */
#ifdef EARLY
layout(early_fragment_tests) in;
#endif
layout(location = 0) out vec4 c;
layout(binding = 2) buffer O { uint o[]; };
layout(push_constant) uniform P { float z; uint draw; };
void main()
{
   atomicAdd(o[draw], 1u);
   c = unpackUnorm4x8(draw + 1u);
}
#endif
#ifdef ZS_READ_FS /* red = depth * 64, green = stencil, blue = draw + 1 */
layout(input_attachment_index = 0, binding = 0) uniform subpassInput zin;
layout(input_attachment_index = 1, binding = 1) uniform usubpassInput sten;
layout(location = 0) out vec4 c;
layout(push_constant) uniform P { float z; uint draw; };
void main() { c = unpackUnorm4x8(uint(subpassLoad(zin).r * 64.0 + 0.5) | subpassLoad(sten).r << 8 | (draw + 1u) << 16); }
#endif
#ifdef GRAD /* i-th input {dx, dy, clamp}: o[3i] SampleGrad, o[3i+1] with min LOD clamp, o[3i+2] the same + feedback */
layout(local_size_x = 1) in;
layout(binding = 0) uniform sampler2D tex;
layout(binding = 2) writeonly buffer O { float o[]; };
layout(binding = 3) readonly buffer S { float s[]; };
void main()
{
   uint i = gl_GlobalInvocationID.x;
   vec2 dx = vec2(s[i * 5u], s[i * 5u + 1u]), dy = vec2(s[i * 5u + 2u], s[i * 5u + 3u]);
   float c = s[i * 5u + 4u];
   vec2 uv = vec2(0.5);
   o[i * 3u] = textureGrad(tex, uv, dx, dy).x;
   o[i * 3u + 1u] = textureGradClampARB(tex, uv, dx, dy, c).x;
#ifdef RES
   vec4 t;
   int code = sparseTextureGradClampARB(tex, uv, dx, dy, c, t);
   o[i * 3u + 2u] = sparseTexelsResidentARB(code) ? t.x : -1.0;
#else
   o[i * 3u + 2u] = -2.0;
#endif
}
#endif

#ifdef LOD_FS /* sample between four texels of the mip that the implicit derivatives select */
layout(location = 0) out vec4 c;
layout(binding = 0) uniform sampler2D tex;
layout(push_constant) uniform P { float scale, lod; int mode; };
void main()
{
   vec2 uv = (gl_FragCoord.xy + 0.5) * scale;
   vec4 v;
   if (mode == 0)
      v = texture(tex, uv);
#ifdef MINLOD
   else if (mode == 2)
      v = textureClampARB(tex, uv, lod);
#endif
   else
      v = textureLod(tex, uv, lod);
   c = vec4(v.x);
}
#endif

#ifdef ROV_VS /* full-screen quad (two triangles) per layer, layers in primitive order */
layout(location = 0) flat out uint layer;
void main()
{
   const vec2 q[6] = vec2[](vec2(-1, -1), vec2(1, -1), vec2(-1, 1), vec2(1, -1), vec2(1, 1), vec2(-1, 1));
   gl_Position = vec4(q[gl_VertexIndex % 6], 0, 1);
   layer = uint(gl_VertexIndex) / 6u;
}
#endif

#ifdef ROV
#ifdef NO_INTERLOCK
#define BEGIN
#define END
#else
layout(INTERLOCK) in;
#define BEGIN beginInvocationInterlockARB();
#define END endInvocationInterlockARB();
#endif
layout(location = 0) flat in uint layer;
#ifdef COLOR
layout(location = 0) out vec4 col;
#endif
/* array layer = sample index; cnt layer `samples` = invocations per pixel (pixel interlock only) */
layout(binding = 1, r32ui) coherent volatile uniform uimage2DArray cnt;
layout(binding = 5, r32ui) coherent volatile uniform uimage2DArray hash;
layout(binding = 6, r32ui) uniform uimage2D atom;
layout(push_constant) uniform P { uint layers, samples, zero; };
uint spin(uint t, uint n)
{
   for (uint i = 0u; i < n; i++)
      t = t * 1664525u + 1013904223u;
   return t & zero; /* zero is 0 at run time: the loop costs time and never changes the data */
}
void main()
{
   ivec2 p = ivec2(gl_FragCoord.xy);
   uint m = uint(gl_SampleMaskIn[0]);
#ifdef SAMPLE_RATE
   m &= 1u << gl_SampleID;
#endif
   /* Earlier layers arrive later: an unordered critical section then commits them out of order. */
   uint z = spin(layer + uint(p.x), (layers - layer) * 16u);
   imageAtomicAdd(atom, p, 1u);
   BEGIN
   for (uint s = 0u; s < samples; s++) {
      if ((m & (1u << s)) == 0u)
         continue;
      ivec3 q = ivec3(p, int(s));
      uint c = imageLoad(cnt, q).x, h = imageLoad(hash, q).x;
      z += spin(c + h, 32u); /* widens the read-to-write window */
      imageStore(cnt, q, uvec4(c + 1u + z));
      imageStore(hash, q, uvec4(h * 3u + layer + 1u + z));
   }
#ifdef PER_PIXEL
   ivec3 a = ivec3(p, int(samples));
   uint n = imageLoad(cnt, a).x;
   z += spin(n, 32u);
   imageStore(cnt, a, uvec4(n + 1u + z));
#endif
   END
#ifdef COLOR
   col = vec4(float(layer) / 255.0);
#endif
}
#endif

#ifdef CONS_VS
layout(push_constant) uniform P { vec2 v[3]; };
void main() { gl_Position = vec4(v[gl_VertexIndex], 0, 1); }
#endif

#ifdef CONS_FS /* layer 0: invocations, layer 1: OR of the input coverage */
layout(location = 0) out vec4 col;
layout(binding = 1, r32ui) uniform uimage2DArray cnt;
void main()
{
   imageAtomicAdd(cnt, ivec3(gl_FragCoord.xy, 0), 1u);
   imageAtomicOr(cnt, ivec3(gl_FragCoord.xy, 1), uint(gl_SampleMaskIn[0]));
   col = vec4(1);
}
#endif

#ifdef ATTR_VS /* w differs per vertex: P.v holds pixel positions, used again every 6 vertices; an instance takes the next 3 */
layout(push_constant) uniform P { vec2 v[6]; float size; };
layout(location = 0) out vec3 pos; /* (pixel position, 1) * w: linear in clip space, so xy / z is the screen position */
layout(location = 1) flat out vec2 fl;
layout(location = 2) flat out uint id;
void main()
{
   int i = gl_VertexIndex + 3 * gl_InstanceIndex;
   float w = 1.0 + float(i % 3);
   vec2 p = v[i % 6];
   pos = vec3(p * w, w);
   fl = vec2(i);
   id = uint(i);
   gl_Position = vec4((p * 2 / size - 1) * w, 0.5 * w, w);
}
#endif

#ifdef ATTR_TCS
layout(vertices = 3) out;
layout(push_constant) uniform P { vec2 v[6]; float size, level; };
layout(location = 0) in vec3 ipos[];
layout(location = 2) flat in uint iid[];
layout(location = 0) out vec3 pos[];
layout(location = 2) out uint id[];
void main()
{
   gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
   pos[gl_InvocationID] = ipos[gl_InvocationID];
   id[gl_InvocationID] = iid[gl_InvocationID];
   gl_TessLevelOuter[0] = gl_TessLevelOuter[1] = gl_TessLevelOuter[2] = gl_TessLevelInner[0] = level;
}
#endif

#ifdef ATTR_TES /* the flat values are those of the patch's first vertex: the provoking vertex is not specified here */
layout(triangles, equal_spacing, ccw) in;
layout(location = 0) in vec3 ipos[];
layout(location = 2) in uint iid[];
layout(location = 0) out vec3 pos;
layout(location = 1) flat out vec2 fl;
layout(location = 2) flat out uint id;
void main()
{
   vec3 c = gl_TessCoord;
   gl_Position = gl_in[0].gl_Position * c.x + gl_in[1].gl_Position * c.y + gl_in[2].gl_Position * c.z;
   pos = ipos[0] * c.x + ipos[1] * c.y + ipos[2] * c.z;
   fl = vec2(iid[0]);
   id = iid[0];
}
#endif

#ifdef ATTR_GS
layout(triangles) in;
layout(triangle_strip, max_vertices = 3) out;
layout(location = 0) in vec3 ipos[];
layout(location = 1) flat in vec2 ifl[];
layout(location = 2) flat in uint iid[];
layout(location = 0) out vec3 pos; /* (pixel position, 1) * w: linear in clip space, so xy / z is the screen position */
layout(location = 1) flat out vec2 fl;
layout(location = 2) flat out uint id;
void main()
{
   for (int i = 0; i < 3; i++) {
      gl_Position = gl_in[i].gl_Position;
      pos = ipos[i];
      fl = ifl[i];
      id = iid[i];
#ifdef PRIM_ID
      gl_PrimitiveID = 5 + 3 * gl_PrimitiveIDIn;
#else
      gl_PrimitiveID = gl_PrimitiveIDIn;
#endif
      EmitVertex();
   }
}
#endif

#ifdef ATTR_FS /* 3 layers per provoking vertex (mod 6): invocations, sum of gl_PrimitiveID + 7919 * vertex, OR of what is wrong */
layout(location = 0) in vec3 pos;
layout(location = 1) flat in vec2 fl;
layout(location = 2) flat in uint id;
layout(binding = 1, r32ui) uniform uimage2DArray cnt;
void main()
{
   uint wrong = all(lessThan(abs(pos.xy / pos.z - gl_FragCoord.xy), vec2(1.0 / 16))) ? 0u : 1u;
   wrong |= fl == vec2(id) ? 0u : 2u;
   wrong |= abs(gl_FragCoord.z - 0.5) < 1.0 / 1024 ? 0u : 4u;
   ivec3 p = ivec3(gl_FragCoord.xy, 3u * (id % 6u));
   imageAtomicAdd(cnt, p, 1u);
   imageAtomicAdd(cnt, p + ivec3(0, 0, 1), uint(gl_PrimitiveID) + 7919u * id);
   imageAtomicOr(cnt, p + ivec3(0, 0, 2), wrong);
}
#endif
