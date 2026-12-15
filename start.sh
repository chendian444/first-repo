#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
case "${1:-}" in
  ''|--load-only) ;;
  *) echo 'Usage: bash start.sh [--load-only]' >&2; exit 2 ;;
esac
parts=(wheel-image.part{1..4})
expected=9d87077e229ca349d66ac024effa1dca6dc6cbeb023fafbf96eb5eb5fe27a449
echo '正在校验镜像分卷…'
actual=$(cat "${parts[@]}" | sha256sum)
if [[ ${actual%% *} != "$expected" ]]; then
  echo '镜像校验失败，请重新下载完整 ZIP 并解压。' >&2
  exit 1
fi
if [[ $(uname -m) != x86_64 ]]; then
  echo '本镜像适用于 Linux x86_64。' >&2
  exit 1
fi
if [[ ${1:-} != --load-only ]]; then
  docker compose config --quiet
fi
cat "${parts[@]}" | docker load
if [[ ${1:-} == --load-only ]]; then exit 0; fi
docker compose up -d --no-build --wait --wait-timeout 420
docker compose ps
echo '发送端 http://127.0.0.1:18080/wheel'
echo '接收端 http://127.0.0.1:18090/wheel-receiver'
