#!/usr/bin/env bash
set -euo pipefail
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$PATH"
# sdkmanager treats an empty proxy variable as a malformed URL.
for name in HTTP_PROXY HTTPS_PROXY http_proxy https_proxy; do
	if [[ -z "${!name:-}" ]]; then unset "$name"; fi
done
if [[ $# == 0 ]]; then
	set -- ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
fi
exec "$@"
