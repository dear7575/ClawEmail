#!/usr/bin/env bash
# 运行 Gradle；只有下载组件失败时才等一会儿重试，编译或测试失败直接结束。
# 已经下载好的会留着，每次重试只补没下完的。用法：在 android 目录里 gradle.sh 任务…
set -uo pipefail

log="${RUNNER_TEMP:-/tmp}/build.log"
waits=(${GRADLE_RETRY_WAITS:-60 180 300})
download='Received status code (429|5[0-9][0-9])|Could not (GET|HEAD|download) |Server returned HTTP response code: (429|5[0-9][0-9])|(Connect|Read|SocketTimeout)[A-Za-z]*: .*timed out'

for wait in "${waits[@]}" ""; do
  ./gradlew "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  if [ "$code" -eq 0 ]; then exit 0; fi
  if [ -z "$wait" ] || ! grep -Eq "$download" "$log"; then exit "$code"; fi
  echo "::warning::下载组件失败，${wait} 秒后重试"
  sleep "$wait"
done
