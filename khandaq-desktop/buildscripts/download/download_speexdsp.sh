#!/bin/bash

#    Copyright © 2026 by The Khandaq Project
#
#    This program is libre software: you can redistribute it and/or modify
#    it under the terms of the GNU General Public License as published by
#    the Free Software Foundation, either version 3 of the License, or
#    (at your option) any later version.
#
#    This program is distributed in the hope that it will be useful,
#    but WITHOUT ANY WARRANTY; without even the implied warranty of
#    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
#    GNU General Public License for more details.
#
#    You should have received a copy of the GNU General Public License
#    along with this program.  If not, see <http://www.gnu.org/licenses/>.

set -euo pipefail

# KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls. The release and digest
# scripts/build-macos-deps.sh pins as well; Linux takes Ubuntu's libspeexdsp-dev.
SPEEXDSP_VERSION=1.2.1
SPEEXDSP_HASH=8c777343e4a6399569c72abc38a95b24db56882c83dbdb6c6424a5f4aeb54d3d

source "$(dirname "$(realpath "$0")")/common.sh"

download_verify_extract_tarball \
    "https://downloads.xiph.org/releases/speex/speexdsp-${SPEEXDSP_VERSION}.tar.gz" \
    "${SPEEXDSP_HASH}"
