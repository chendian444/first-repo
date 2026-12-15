#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
export WHEEL_ROLE=receiver
export WHEEL_UI_PORT=${WHEEL_UI_PORT:-18090}
export WHEEL_API_PORT=${WHEEL_API_PORT:-18092}
export WHEEL_RECEIVE_PORT=${WHEEL_RECEIVE_PORT:-19031}
exec bash start-system.sh
