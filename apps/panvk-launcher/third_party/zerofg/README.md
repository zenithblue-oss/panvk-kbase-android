# ZeroFG (vendored, unmodified files)

- Upstream: https://github.com/ZeroFGLabs/ZeroFG, version 1.3.0, commit `1e4b887c535d68d94051a9603026d04f60994e0b`
- Copyright 2026 hy300leosquizz and the ZeroFG contributors
- License: `Apache-2.0 OR GPL-2.0-or-later`, used here under Apache-2.0 (`LICENSE` in this directory, copied from upstream)
- Local changes: none

Copied: the interface (`include/`), the engines ReallyZero and Zero (`src/zerofg.cc`, `src/df/`, `src/rc7/`, the headers in `src/`) and their shaders as
compiled by upstream (`shaders/prebuilt/rc3/`). Their sources are in `shaders/` of the upstream repository.

Not copied: the code of the HUD layer (only its header), `host/` and `legacy/`. `app/src/main/cpp/framegen.cc`
has empty functions in the place of the HUD layer and is PanPlay's own code, like everything that calls ZeroFG.
