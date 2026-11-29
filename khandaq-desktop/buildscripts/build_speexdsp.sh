#!/bin/bash

# SPDX-License-Identifier: GPL-3.0-or-later
#     Copyright (c) 2026 by The Khandaq Project

# KHANDAQ (parity 28.11.2026, calls #240): SpeexDSP takes the sound of a call out of the
# microphone (audio/src/backend/echocanceller.cpp). Floating point, without the examples.

set -euo pipefail

readonly SCRIPT_DIR="$(dirname "$(realpath "$0")")"

source "${SCRIPT_DIR}/build_utils.sh"

parse_arch --dep "speexdsp" --supported "win32 win64 macos" "$@"

"${SCRIPT_DIR}/download/download_speexdsp.sh"

LDFLAGS="-fstack-protector ${CROSS_LDFLAG}" \
CFLAGS="-O2 -g0 ${CROSS_CFLAG}" \
    ./configure "${HOST_OPTION}" \
                             "--prefix=${DEP_PREFIX}" \
                             --enable-shared \
                             --disable-static \
                             --disable-examples

make -j "${MAKE_JOBS}"
make install
