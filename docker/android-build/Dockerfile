# Build environment for scripts/build-android.sh: the host codegen tools
# (mesa_clc, vtn_bindgen2, panfrost_compile, built against LLVM 18) and the
# Android NDK for the arm64 driver.
#
#   docker build -t panvk-android-build docker/android-build
#   docker run --rm -v <work dir>:/work -w /work/fork panvk-android-build \
#     sh -c 'MESA=/work/mesa scripts/build-android.sh --profile g57-v9-jm'
FROM ubuntu:24.04

ARG NDK_VERSION=r27c
ARG NDK_SHA1=090e8083a715fdb1a3e402d0763c388abb03fb4e

ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends \
      bison build-essential ca-certificates clang-18 cmake curl flex git \
      glslang-tools libclang-18-dev libclc-18-dev libdrm-dev libelf-dev \
      libexpat1-dev libllvmspirvlib-18-dev libx11-dev libx11-xcb-dev \
      libxcb-dri3-dev libxcb-present-dev libxcb-randr0-dev libxcb-shm0-dev \
      libxcb-sync-dev libxcb-xfixes0-dev libxcb1-dev libxshmfence-dev \
      llvm-18-dev ninja-build pkg-config python3 python3-mako python3-packaging \
      python3-pip python3-ply python3-yaml spirv-tools unzip zlib1g-dev \
    && rm -rf /var/lib/apt/lists/*
# Mesa 26.3 needs meson >= 1.4; Ubuntu 24.04 ships 1.3.
RUN pip3 install --break-system-packages 'meson==1.6.1'

RUN curl -fsSL -o /tmp/ndk.zip \
      "https://dl.google.com/android/repository/android-ndk-${NDK_VERSION}-linux.zip" \
    && echo "${NDK_SHA1}  /tmp/ndk.zip" | sha1sum -c - \
    && mkdir -p /opt/android-sdk/ndk \
    && unzip -q /tmp/ndk.zip -d /opt/android-sdk/ndk \
    && rm /tmp/ndk.zip
ENV ANDROID_NDK_ROOT=/opt/android-sdk/ndk
