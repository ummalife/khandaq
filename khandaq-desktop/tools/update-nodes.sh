#!/bin/bash

#   Copyright © 2020 by The qTox Project Contributors
#
#   This file is part of qTox, a Qt-based graphical interface for Tox.
#   qTox is libre software: you can redistribute it and/or modify
#   it under the terms of the GNU General Public License as published by
#   the Free Software Foundation, either version 3 of the License, or
#   (at your option) any later version.
#
#   qTox is distributed in the hope that it will be useful,
#   but WITHOUT ANY WARRANTY; without even the implied warranty of
#   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
#   GNU General Public License for more details.
#
#   You should have received a copy of the GNU General Public License
#   along with qTox.  If not, see <http://www.gnu.org/licenses/>


# script to update the list of bootstrap nodes
#
# it should be run before releasing a new version
#
# KHANDAQ (network, RU 2026-11): res/nodes.json is generated, as are the other clients' lists, from the
# registry config/khandaq_bootstrap_nodes.json (docs/NETWORK.md, "Bootstrap list, tiers and the fast
# set"). A raw copy of the nodes.tox.chat scan would drop the tiers and the fast set and fail the gate.
##
# requires:
#  * python3 (3.9 or newer)

# usage:
#
#   ./$script
#
# then review the node set the refresh printed and the diff of the four lists before committing.


set -eu -o pipefail

readonly SCRIPT_DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" && pwd )"
readonly ROOT_DIR="$SCRIPT_DIR/../.."

python3 "$ROOT_DIR/scripts/refresh-bootstrap-registry.py"
python3 "$ROOT_DIR/scripts/sync-all-bootstrap-nodes.py"
python3 "$ROOT_DIR/scripts/check-bootstrap-nodes.py"
