#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
mvn -f backend/pom.xml clean package -DskipTests
npm --prefix frontend ci
npm --prefix frontend run build
npm --prefix bridge ci --omit=dev
mkdir -p runtime
cp backend/target/data-compress-control-system-v5-5.0.0.jar runtime/wheel-replay-system.jar
echo 'Build complete. Run start-receiver.sh, then start-system.sh.'
