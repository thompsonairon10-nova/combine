#!/usr/bin/env bash
set -eu
ROOT=$(cd "$(dirname "$0")/../../../.." && pwd)
SRC="$ROOT/apps/phone-android/src/com/nova/agent"
TC=${NOVA_TOOLCHAIN:-$HOME/workspace/nova-apk/toolchain}
LIB="$TC/kotlin-2.4.21/lib"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
"$TC/jdk17/bin/java" -cp "$LIB/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -classpath "$LIB/kotlin-stdlib.jar" -d "$TMP" \
  "$SRC/NovaTerminalEchoSuppressor.kt" "$SRC/NovaTerminalAssistantEchoSuppressor.kt" "$(dirname "$0")/Fixture.kt"
"$TC/jdk17/bin/java" -cp "$TMP:$LIB/kotlin-stdlib.jar" com.nova.agent.FixtureKt
