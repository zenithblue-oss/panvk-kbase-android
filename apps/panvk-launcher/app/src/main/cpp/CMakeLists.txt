cmake_minimum_required(VERSION 3.22)
project(panvklauncher C CXX)

add_library(panvklauncher SHARED
    probe.c
)

target_compile_options(panvklauncher PRIVATE -w -O2 -fvisibility=default)
target_link_libraries(panvklauncher PRIVATE log dl)

# Built-in X server natives. Sources are Winlator (LGPL-2.1), see third_party/winlator/README.md.
add_library(winlator SHARED
    winlator/drawable.c
    winlator/sysvshared_memory.c
    winlator/xconnector_epoll.c
    winlator/ahb.c
)
target_compile_options(winlator PRIVATE -O2 -Wno-unused-function -Wimplicit-function-declaration)
target_link_options(winlator PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed")
target_link_libraries(winlator PRIVATE log android jnigraphics EGL GLESv2)

# Frame generation. ZeroFG is third-party code (Apache-2.0), see third_party/zerofg/README.md.
set(ZEROFG ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/zerofg)
add_library(framegen SHARED
    framegen.cc
    ${ZEROFG}/src/zerofg.cc
    ${ZEROFG}/src/df/df_context.cc
    ${ZEROFG}/src/rc7/rc7_context.cc
)
target_include_directories(framegen PRIVATE ${ZEROFG}/include ${ZEROFG}/src ${ZEROFG}/shaders/prebuilt/rc3)
target_compile_features(framegen PRIVATE cxx_std_20)
target_compile_options(framegen PRIVATE -O2 -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(framegen PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed" "-Wl,--gc-sections")
target_link_libraries(framegen PRIVATE log android vulkan)

add_library(VkLayer_fbread SHARED
    fbread_layer.c
)
target_compile_options(VkLayer_fbread PRIVATE -O2 -fvisibility=hidden)
target_link_options(VkLayer_fbread PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed")
target_link_libraries(VkLayer_fbread PRIVATE log)

# LD_PRELOAD shim: Android gamepad shm -> SDL virtual Xbox 360 pad for Wine's winebus.
add_library(padshim SHARED
    padshim.c
)
target_compile_options(padshim PRIVATE -O2 -fvisibility=hidden)
target_link_options(padshim PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed")
target_link_libraries(padshim PRIVATE log dl)

# LD_PRELOAD shim: the archive cache of Fallout 4 as mappings of its files instead of in the swap.
add_library(filereads SHARED
    filereads.c
)
target_compile_options(filereads PRIVATE -O2 -fvisibility=hidden)
target_link_options(filereads PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed")
target_link_libraries(filereads PRIVATE log)

# libGL.so.1 stand-in for the imagefs libgstgl (winegstreamer -> WMA decoder); Containers.glxStubDir links it.
add_library(glxstub SHARED
    glxstub.c
)
target_compile_options(glxstub PRIVATE -O2 -fvisibility=hidden)
target_link_options(glxstub PRIVATE "-Wl,-soname,libGL.so.1" "-Wl,-z,max-page-size=16384")

# LD_PRELOAD shim: memfd_create for Android < 11 (libxshmfence dlopen).
add_library(memfdshim SHARED
    memfdshim.c
)
target_compile_options(memfdshim PRIVATE -O2 -fvisibility=hidden)
target_link_options(memfdshim PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--as-needed")
