#!/usr/bin/env bash
# apk-build.sh — Nova's shipped no-Gradle APK packaging pipeline (vc124).
#
# Packages ONE scaffolded project (marker file nova-apk.project +
# AndroidManifest.xml, framework Views/XML, Java and/or Kotlin, plain
# .jar libraries vendored in libs/) into a signed, verified .apk.
# No Gradle. No network. One tool at a time.
#
# Toolchain layout (payload, $PREFIX/opt/android/):
#   bin/aapt2  bin/aapt  bin/zipalign  bin/adb  bin/fastboot
#                                          native pins (build-tools 37.0.0, static ARM64)
#   lib/d8.jar  lib/apksigner.jar  lib/core-lambda-stubs.jar
#                                          build-tools 37.0.0 jars (Google's own)
#   platforms/android-34/android.jar         API 34 platform
#   platforms/android-35/android.jar         API 35 platform
#   kotlin/lib/kotlin-compiler.jar           JetBrains Kotlin 2.2.21
#   kotlin/lib/kotlin-stdlib.jar
# The pipeline links against the platform jar matching the
# project's targetSdk when the kit carries it, else API 34.
# Native tools are resolved through ONE variable, APK_TOOLS_BIN
# (default $PREFIX/opt/android/bin), so a native-pin swap is a file
# replacement, never a script rewrite.
#
# Signing key (per-app, never the payload, never Nova's own signer):
#   ${APK_SIGNING_DIR:-$HOME/.nova-android/signing}/
#     nova-app.keystore  ks.pass (0600)  fingerprint.txt
# Generated lazily at the first build that finds none. The self-test
# points APK_SIGNING_DIR inside its own TMPDIR staging, so it only
# ever signs with a throwaway key that is destroyed with the staging.
#
# Entry guards (vc124 Phase 2, coordinator ruling RULING-hfix): at
# step 0, after the marker/manifest read and before step 1,
# out-of-scope shapes are refused BY NAME with the design §4 missing
# piece (Jetpack Compose, .aar libraries, native/JNI code, kapt —
# content-detected, not only marker-declared), the manifest package
# must live under com.nova.built.* or equal com.nova.agent.
# Step 8 refuses to sign when exactly one of the keystore /
# fingerprint.txt pair stands.
#
# Failure grammar: the first failing step stops the pipeline; the log
# line immediately before "DONE exit=1" names the step number + role,
# e.g.  step 5 (d8): ...
# Success ends with "DONE exit=0" only after step 9's verify leg
# passes AND the finished APK's badging equals the manifest values
# read at step 0.
#
# FULL APK ROAD (Lane C, owner order 2026-11-29): two env-gated
# additions; without them the default remains the scaffold road,
# using per-app signing and scaffold project intake.
#   APK_ROAD=full — the intake takes ANY Android project, not only
#     her scaffolds: a Gradle app-module layout (app/src/main/...) or
#     a plain root layout is staged into the pipeline layout under
#     build/apk-road-stage (the original project is never mutated;
#     output lands in the original project's dist/), and the values
#     Gradle keeps out of the manifest (applicationId / namespace,
#     versionCode, versionName, minSdk, targetSdk) are read from the
#     module build.gradle into the staged manifest. The namespace
#     gate relaxes to match: any package, including com.nova.agent,
#     is allowed. The
#     platform jar is the highest the kit carries at or below the
#     project's targetSdk, and d8 dexes at the project's own minSdk.
#     The shape refusals (Compose / AAR / JNI / kapt) stand by name —
#     the kit carries no NDK and no Compose coupling, and a refusal
#     that names its missing piece is the honest shape. In full
#     road the run also writes dist/handoff-facts.txt (the facts
#     the workshop hand-off is composed from).
#   APK_OUT_MODE=perapp|unsigned|test (default perapp) — what the
#     finished package is. perapp: the shipped road (her per-app
#     key, dist/<Name>.apk). unsigned: no signing step at all;
#     dist/<Name>-UNSIGNED.apk — signed by no one, the workshop
#     hand-off shape. test: signed with her dedicated on-phone
#     TEST key (nova-test.keystore, DN "CN=Nova TEST stamp") as
#     dist/<Name>-TEST-STAMP.apk — a real seal that is NOT the
#     workshop signature, named so it can never be mistaken for it.

set -u

# ---------------------------------------------------------------- tools
PREFIX="${PREFIX:-}"
ANDROID_TOOLS="${APK_TOOLS_HOME:-$PREFIX/opt/android}"
APK_TOOLS_BIN="${APK_TOOLS_BIN:-$ANDROID_TOOLS/bin}"
AAPT2="$APK_TOOLS_BIN/aapt2"
AAPT="$APK_TOOLS_BIN/aapt"
ZIPALIGN="$APK_TOOLS_BIN/zipalign"
D8_JAR="$ANDROID_TOOLS/lib/d8.jar"
APKSIGNER_JAR="$ANDROID_TOOLS/lib/apksigner.jar"
ANDROID_JAR="$ANDROID_TOOLS/platforms/android-34/android.jar"
KOTLIN_HOME="$ANDROID_TOOLS/kotlin"
KOTLIN_COMPILER_JAR="$KOTLIN_HOME/lib/kotlin-compiler.jar"
KOTLIN_STDLIB_JAR="$KOTLIN_HOME/lib/kotlin-stdlib.jar"

if [ -n "${JAVA_HOME:-}" ]; then
  JAVA="$JAVA_HOME/bin/java"; JAVAC="$JAVA_HOME/bin/javac"
  JAR="$JAVA_HOME/bin/jar";   KEYTOOL="$JAVA_HOME/bin/keytool"
else
  JAVA="java"; JAVAC="javac"; JAR="jar"; KEYTOOL="keytool"
fi

STEP=0; ROLE="stage"
fail() { echo "step $STEP ($ROLE): $*" >&2; echo "DONE exit=1"; exit 1; }
step() { STEP="$1"; ROLE="$2"; echo "== step $STEP ($ROLE) =="; }
run() { echo "+ $*"; "$@" || fail "command failed: $1"; }

# Lane C: the road + output mode (defaults are the shipped road).
ROAD="${APK_ROAD:-scaffold}"
OUT_MODE="${APK_OUT_MODE:-perapp}"
case "$OUT_MODE" in
  perapp|unsigned|test) ;;
  *) fail "unknown APK_OUT_MODE '$OUT_MODE' — expected perapp, unsigned or test" ;;
esac
[ "$ROAD" = "full" ] || ROAD="scaffold"

# ---------------------------------------------------------------- step 0: stage
step 0 "stage"
P="${1:-.}"
[ -d "$P" ] || fail "project dir not found: $P"
P="$(cd "$P" && pwd)"
PORIG="$P"
DIST="$P/dist"
if [ "$ROAD" = "full" ]; then
  # FULL-ROAD INTAKE: a scaffold (marker + manifest at the root)
  # passes as shipped. A Gradle app module (app/src/main/...) or a
  # plain root layout (manifest at the root, no marker) is staged
  # into the pipeline layout under build/apk-road-stage: sources,
  # res, assets and jar libraries are COPIED, the Gradle-held
  # values are written into the staged manifest, and a marker is
  # synthesized. The original project is never mutated; the
  # finished package lands in the original project's dist/.
  if [ -f "$P/nova-apk.project" ] && [ -f "$P/AndroidManifest.xml" ]; then
    echo "full road intake: scaffold layout at $P (as shipped)"
  elif [ -f "$P/app/src/main/AndroidManifest.xml" ] || [ -f "$P/AndroidManifest.xml" ]; then
    if [ -f "$P/app/src/main/AndroidManifest.xml" ]; then
      SRCMAIN="$P/app/src/main"
      MODGRADLE="$P/app/build.gradle"; [ -f "$P/app/build.gradle.kts" ] && MODGRADLE="$P/app/build.gradle.kts"
    else
      SRCMAIN="$P"
      MODGRADLE="$P/build.gradle"; [ -f "$P/build.gradle.kts" ] && MODGRADLE="$P/build.gradle.kts"
    fi
    STAGE="$P/build/apk-road-stage"
    rm -rf "$STAGE"; mkdir -p "$STAGE/proj/src" "$STAGE/proj/libs"
    cp "$SRCMAIN/AndroidManifest.xml" "$STAGE/proj/AndroidManifest.xml" || fail "could not stage the project's manifest"
    [ -d "$SRCMAIN/res" ] && cp -r "$SRCMAIN/res" "$STAGE/proj/res"
    [ -d "$SRCMAIN/assets" ] && cp -r "$SRCMAIN/assets" "$STAGE/proj/assets"
    [ -d "$SRCMAIN/jniLibs" ] && cp -r "$SRCMAIN/jniLibs" "$STAGE/proj/jniLibs"
    for d in "$SRCMAIN/java" "$SRCMAIN/kotlin"; do
      [ -d "$d" ] && cp -r "$d/." "$STAGE/proj/src/"
    done
    if [ "$SRCMAIN" = "$P" ] && [ -d "$P/src" ]; then cp -r "$P/src/." "$STAGE/proj/src/"; fi
    for j in "$P"/app/libs/*.jar "$P"/libs/*.jar; do
      [ -e "$j" ] && cp "$j" "$STAGE/proj/libs/"
    done
    command -v python3 >/dev/null 2>&1 || fail "the full road reads this project's Gradle values into its manifest with python3, and python3 was not found in her Linux — the project's values could not be read"
    APK_MANIFEST_OUT="$STAGE/proj/AndroidManifest.xml" APK_GRADLE_FILE="$MODGRADLE" python3 - <<'PYMANIFEST' || fail "could not read this project's Gradle values (applicationId / namespace, versionCode, versionName, minSdk, targetSdk) into its manifest — those values stand in the module build.gradle's defaultConfig or in the manifest itself, and one of them could not be read"
import os, re, sys
mpath = os.environ["APK_MANIFEST_OUT"]
gpath = os.environ.get("APK_GRADLE_FILE", "")
gradle = ""
if gpath and os.path.isfile(gpath):
    gradle = open(gpath, encoding="utf-8", errors="replace").read()
def gval(*pats):
    for pat in pats:
        m = re.search(pat, gradle)
        if m:
            return m.group(1)
    return None
pkg = gval(r'applicationId\s*=?\s*"([^"]+)"', r"applicationId\s*=?\s*'([^']+)'",
           r'namespace\s*=?\s*"([^"]+)"', r"namespace\s*=?\s*'([^']+)'")
vc = gval(r'versionCode\s*=?\s*(\d+)')
vn = gval(r'versionName\s*=?\s*"([^"]+)"', r"versionName\s*=?\s*'([^']+)'")
minsdk = gval(r'minSdk\s*=?\s*(\d+)', r'minSdkVersion\s*=?\s*(\d+)')
tgsdk = gval(r'targetSdk\s*=?\s*(\d+)', r'targetSdkVersion\s*=?\s*(\d+)')
man = open(mpath, encoding="utf-8").read()
m = re.search(r'<manifest\b[^>]*>', man)
if not m:
    sys.exit(1)
tag = m.group(0)
add = ""
if 'package=' not in tag and pkg:
    add += ' package="%s"' % pkg
if 'android:versionCode=' not in tag and vc:
    add += ' android:versionCode="%s"' % vc
if 'android:versionName=' not in tag and vn:
    add += ' android:versionName="%s"' % vn
if add:
    newtag = tag[:-1].rstrip() + add + '>'
    man = man[:m.start()] + newtag + man[m.end():]
    m = re.search(r'<manifest\b[^>]*>', man)
um = re.search(r'<uses-sdk\b[^>]*>', man)
if um:
    utag = um.group(0)
    uadd = ""
    if 'android:minSdkVersion=' not in utag and minsdk:
        uadd += ' android:minSdkVersion="%s"' % minsdk
    if 'android:targetSdkVersion=' not in utag and tgsdk:
        uadd += ' android:targetSdkVersion="%s"' % tgsdk
    if uadd:
        newu = utag[:-1].rstrip()
        if newu.endswith('/'):
            newu = newu[:-1].rstrip()
        newu += uadd + ' />'
        man = man[:um.start()] + newu + man[um.end():]
elif minsdk or tgsdk:
    ins = '\n    <uses-sdk'
    if minsdk:
        ins += ' android:minSdkVersion="%s"' % minsdk
    if tgsdk:
        ins += ' android:targetSdkVersion="%s"' % tgsdk
    ins += ' />'
    man = man[:m.end()] + ins + man[m.end():]
open(mpath, "w", encoding="utf-8").write(man)
PYMANIFEST
    LBL="$(sed -n 's/.*android:label="\([^"]*\)".*/\1/p' "$STAGE/proj/AndroidManifest.xml" | head -n 1)"
    case "$LBL" in @*|"") LBL="";; esac
    printf 'name=%s
shape=
' "${LBL:-App}" > "$STAGE/proj/nova-apk.project"
    P="$STAGE/proj"
    DIST="$PORIG/dist"
    echo "full road intake: staged $SRCMAIN into the pipeline layout at $P (original untouched; output lands in $DIST)"
  else
    fail "no Android project stands here for the full road: no nova-apk.project marker + manifest at the root, no manifest at the root, and no app/src/main/AndroidManifest.xml — nothing was built"
  fi
fi
[ -f "$P/nova-apk.project" ]    || fail "no nova-apk.project marker in $P — not a scaffolded APK project"
[ -f "$P/AndroidManifest.xml" ] || fail "no AndroidManifest.xml in $P"

MANIFEST="$P/AndroidManifest.xml"
PKG="$(sed -n 's/.*package="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
VC="$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
VN="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
MINSDK="$(sed -n 's/.*android:minSdkVersion="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
TGSDK="$(sed -n 's/.*android:targetSdkVersion="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
[ -n "$PKG" ]    || fail "manifest package unreadable"
[ -n "$VC" ]     || fail "manifest versionCode unreadable"
[ -n "$VN" ]     || fail "manifest versionName unreadable"
[ -n "$MINSDK" ] || fail "manifest minSdkVersion unreadable"
[ -n "$TGSDK" ]  || fail "manifest targetSdkVersion unreadable"
APP_NAME="$(sed -n 's/^name=//p' "$P/nova-apk.project" | head -n 1)"
[ -n "$APP_NAME" ] || APP_NAME="$(echo "$PKG" | sed 's/.*\.//')"
SHAPE="$(sed -n 's/^shape=//p' "$P/nova-apk.project" | head -n 1)"
echo "project: $P"
echo "package=$PKG versionCode=$VC versionName=$VN minSdk=$MINSDK targetSdk=$TGSDK app=$APP_NAME shape=${SHAPE:-<unrecorded>}"

# Platform selection (vc124 SDK addition, owner order 2026-11-20):
# the platform jar matching the project's targetSdk wins when the
# kit carries it (API 34 and API 35 ship); the API 34 default stands
# otherwise.
if [ -f "$ANDROID_TOOLS/platforms/android-$TGSDK/android.jar" ]; then
  ANDROID_JAR="$ANDROID_TOOLS/platforms/android-$TGSDK/android.jar"
elif [ "$ROAD" = "full" ]; then
  # Full road: the highest platform the kit carries at or below the
  # project's targetSdk; failing that, the highest it carries.
  case "$TGSDK" in ''|*[!0-9]*) ;; *)
    BEST=""
    for d in "$ANDROID_TOOLS"/platforms/android-*/; do
      n="$(basename "$d" | sed 's/android-//')"
      case "$n" in ''|*[!0-9]*) continue;; esac
      if [ "$n" -le "$TGSDK" ] && { [ -z "$BEST" ] || [ "$n" -gt "$BEST" ]; }; then BEST="$n"; fi
    done
    if [ -z "$BEST" ]; then
      BEST="$(ls "$ANDROID_TOOLS/platforms" 2>/dev/null | sed -n 's/^android-\([0-9]*\)$/\1/p' | sort -n | tail -n 1)"
    fi
    [ -n "$BEST" ] && ANDROID_JAR="$ANDROID_TOOLS/platforms/android-$BEST/android.jar"
    ;;
  esac
fi
echo "platform jar: $ANDROID_JAR"

# ---- out-of-scope shape refusals (G-1, design §4): content-detected
# at entry, before step 1 runs; each refusal names the missing piece.
# Adapted from Track I's reference script (PATCHES.md §2.1); the
# failure grammar stays this script's own step/DONE form.
# shellcheck disable=SC2086
GRADLE_FILES="$P/build.gradle $P/build.gradle.kts $P/settings.gradle $P/settings.gradle.kts"
if [ "$SHAPE" = "compose" ] \
   || grep -rq 'androidx\.compose' "$P/src" 2>/dev/null \
   || grep -q 'androidx\.compose\|composeOptions\|kotlinCompilerExtensionVersion' $GRADLE_FILES 2>/dev/null; then
  fail "out-of-scope project refused by name: Jetpack Compose — this project needs the Compose compiler coupling and its library set, which the on-phone packaging does not carry; the same app re-scaffolded in Kotlin+XML packages here"
fi
if [ "$SHAPE" = "appcompat" ] || [ "$SHAPE" = "material" ] \
   || find "$P" -path "$P/build" -prune -o -name '*.aar' -type f -print 2>/dev/null | grep -q .; then
  fail "out-of-scope project refused by name: AAR libraries — this project needs AAR resource merging and library R-class generation, which the on-phone packaging does not carry; framework Views and widgets cover the same screens and package here"
fi
if find "$P" -path "$P/build" -prune -o -type d -name 'jni' -print 2>/dev/null | grep -q . \
   || find "$P" -path "$P/build" -prune -o -name '*.so' -type f -print 2>/dev/null | grep -q .; then
  fail "out-of-scope project refused by name: native (JNI) code — this project needs the Android NDK for native (JNI) code, which the on-phone packaging does not carry; a pure Java/Kotlin implementation of the same app packages here"
fi
if [ "$SHAPE" = "kapt" ] \
   || grep -q 'kapt\|annotationProcessor\|androidx\.room\|dagger\.hilt' $GRADLE_FILES 2>/dev/null; then
  fail "out-of-scope project refused by name: annotation processing (kapt) — this project needs annotation processing (kapt), which the on-phone packaging does not carry; hand-written equivalent code packages here"
fi

# ---- namespace gate (G-2): scaffolded apps live under
# com.nova.built.*; Nova's own com.nova.agent package is also allowed.
if [ "$ROAD" != "full" ]; then
  case "$PKG" in
    com.nova.agent|com.nova.built.*)
      ;;
    *)
      fail "package $PKG is outside the com.nova.built.* namespace (except Nova's own com.nova.agent) — refusing to package it" ;;
  esac
fi
for t in "$AAPT2" "$ZIPALIGN"; do [ -x "$t" ] || fail "tool missing or not executable: $t"; done
for j in "$D8_JAR" "$APKSIGNER_JAR" "$ANDROID_JAR"; do [ -r "$j" ] || fail "tool file missing or unreadable: $j"; done

B="$P/build/apk-pipeline"
rm -rf "$B"
mkdir -p "$B/res-compiled" "$B/gen" "$B/classes" "$B/dex"
rm -rf "$DIST"; mkdir -p "$DIST"   # deterministic output, cleaned at start

HAS_KT=0; find "$P/src" -name '*.kt' 2>/dev/null | grep -q . && HAS_KT=1
if [ "$HAS_KT" = 1 ]; then
  [ -r "$KOTLIN_COMPILER_JAR" ] || fail "Kotlin sources present but kotlin-compiler.jar missing: $KOTLIN_COMPILER_JAR"
  [ -r "$KOTLIN_STDLIB_JAR" ]   || fail "Kotlin sources present but kotlin-stdlib.jar missing: $KOTLIN_STDLIB_JAR"
fi
LIB_CP=""; LIB_JARS=""
for j in "$P"/libs/*.jar; do
  [ -e "$j" ] || continue
  LIB_CP="$LIB_CP:$j"; LIB_JARS="$LIB_JARS $j"
done

# ---------------------------------------------------------------- step 1: compile resources
step 1 "aapt2 compile"
if [ -d "$P/res" ]; then
  run "$AAPT2" compile --dir "$P/res" -o "$B/res-compiled/res.zip"
else
  echo "no res/ dir — skipping resource compile"
fi

# ---------------------------------------------------------------- step 2: link
step 2 "aapt2 link"
LINK_ARGS="-o $B/unsigned.apk -I $ANDROID_JAR --manifest $MANIFEST --java $B/gen
  --min-sdk-version $MINSDK --target-sdk-version $TGSDK
  --version-code $VC --version-name $VN"
[ -d "$P/assets" ] && LINK_ARGS="$LINK_ARGS -A $P/assets"
[ -f "$B/res-compiled/res.zip" ] && LINK_ARGS="$LINK_ARGS $B/res-compiled/res.zip"
# shellcheck disable=SC2086
run "$AAPT2" link $LINK_ARGS
[ -f "$B/unsigned.apk" ] || fail "link produced no unsigned.apk"

# ---------------------------------------------------------------- step 3: Kotlin (only if .kt present)
if [ "$HAS_KT" = 1 ]; then
  step 3 "kotlinc"
  find "$P/src" \( -name '*.kt' -o -name '*.java' \) > "$B/src-list.txt"
  find "$B/gen" -name 'R.java' >> "$B/src-list.txt"
  [ -s "$B/src-list.txt" ] || fail "no sources found under src/"
  run "$JAVA" -Xmx512M -Dkotlin.daemon.enabled=false \
    -cp "$KOTLIN_COMPILER_JAR" \
    org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -cp "$ANDROID_JAR$LIB_CP:$KOTLIN_STDLIB_JAR" \
    -jvm-target 1.8 \
    -d "$B/classes" @"$B/src-list.txt"
else
  echo "== step 3 (kotlinc) skipped — no .kt sources =="
fi

# ---------------------------------------------------------------- step 4: Java
step 4 "javac"
find "$P/src" -name '*.java' > "$B/java-list.txt"
find "$B/gen" -name 'R.java' >> "$B/java-list.txt"
grep -q . "$B/java-list.txt" || { [ "$HAS_KT" = 1 ] || fail "no .java, no .kt and no generated R.java — nothing to compile"; }
if grep -q . "$B/java-list.txt"; then
  run "$JAVAC" -encoding UTF-8 -source 8 -target 8 \
    -bootclasspath "$ANDROID_JAR" \
    -cp "$ANDROID_JAR$LIB_CP:$B/classes" \
    -d "$B/classes" @"$B/java-list.txt"
fi
find "$B/classes" -name '*.class' | grep -q . || fail "compilation produced no .class files"

# ---------------------------------------------------------------- step 5: dex
step 5 "d8"
DEX_MIN_API=26
if [ "$ROAD" = "full" ]; then
  case "$MINSDK" in ''|*[!0-9]*) ;; *) DEX_MIN_API="$MINSDK";; esac
fi
DEX_INPUTS="$(find "$B/classes" -name '*.class')"
[ "$HAS_KT" = 1 ] && DEX_INPUTS="$DEX_INPUTS $KOTLIN_STDLIB_JAR"
# hollow-jar guard: a plain jar input contributing zero classes fails the build
for j in $LIB_JARS; do
  n="$("$JAR" tf "$j" 2>/dev/null | grep -c '\.class$' || true)"
  [ "${n:-0}" -gt 0 ] || fail "vendored jar contributes zero classes: $j"
done
# shellcheck disable=SC2086
run "$JAVA" -Xmx512M -cp "$D8_JAR" com.android.tools.r8.D8 \
  --lib "$ANDROID_JAR" --min-api "$DEX_MIN_API" \
  --output "$B/dex" $DEX_INPUTS $LIB_JARS
ls "$B"/dex/classes*.dex >/dev/null 2>&1 || fail "d8 produced no classes*.dex"

# ---------------------------------------------------------------- step 6: assemble (JDK jar — no zip binary exists in her Linux)
step 6 "assemble"
run cp "$B/unsigned.apk" "$B/with-dex.apk"
( cd "$B/dex" && run "$JAR" uf "$B/with-dex.apk" classes*.dex ) || fail "jar could not add classes*.dex to the linked APK"

# ---------------------------------------------------------------- step 7: align
step 7 "zipalign"
run "$ZIPALIGN" -f -P 16 4 "$B/with-dex.apk" "$B/aligned.apk"

# ---------------------------------------------------------------- step 8: sign
if [ "$OUT_MODE" = "unsigned" ]; then
  step 8 "no signing — unsigned output (the workshop hand-off shape)"
  echo "output mode: UNSIGNED — this package is signed by no one. It cannot be installed as a finished app; it is handed to the workshop for signing, and it comes back by the owner's hand."
  OUT="$DIST/$APP_NAME-UNSIGNED.apk"
  run cp "$B/aligned.apk" "$OUT"
  [ -f "$OUT" ] || fail "unsigned output produced no APK at $OUT"
  step 9 "verify (structure + badging; no signature to verify)"
  run "$ZIPALIGN" -c -P 16 -v 4 "$OUT"
  if [ -x "$AAPT2" ]; then BADGE="$("$AAPT2" dump badging "$OUT")" || fail "aapt2 dump badging failed on the finished APK"
  elif [ -x "$AAPT" ]; then BADGE="$("$AAPT" dump badging "$OUT")" || fail "aapt dump badging failed on the finished APK"
  else fail "no badging tool (aapt2/aapt) available"; fi
  echo "$BADGE" | head -n 3
  B_PKG="$(echo "$BADGE" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
  B_VC="$(echo "$BADGE"  | sed -n "s/^package: .*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
  B_VN="$(echo "$BADGE"  | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
  B_MIN="$(echo "$BADGE" | sed -n -e "s/^sdkVersion:'\([^']*\)'.*/\1/p" -e "s/^minSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
  B_TG="$(echo "$BADGE"  | sed -n "s/^targetSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
  [ "$B_PKG" = "$PKG" ]    || fail "badging mismatch: package is '$B_PKG', manifest says '$PKG'"
  [ "$B_VC" = "$VC" ]      || fail "badging mismatch: versionCode is '$B_VC', manifest says '$VC'"
  [ "$B_VN" = "$VN" ]      || fail "badging mismatch: versionName is '$B_VN', manifest says '$VN'"
  [ "$B_MIN" = "$MINSDK" ] || fail "badging mismatch: minSdk is '$B_MIN', manifest says '$MINSDK'"
  [ "$B_TG" = "$TGSDK" ]   || fail "badging mismatch: targetSdk is '$B_TG', manifest says '$TGSDK'"
  echo "badging == manifest: package=$B_PKG versionCode=$B_VC versionName=$B_VN minSdk=$B_MIN targetSdk=$B_TG"
  echo "stamp: UNSIGNED (signed by no one)"
  run sha256sum "$OUT"
  if [ "$ROAD" = "full" ]; then
    { echo "app=$APP_NAME"; echo "package=$PKG"; echo "versionCode=$VC"; echo "versionName=$VN"; echo "minSdk=$MINSDK"; echo "targetSdk=$TGSDK"; echo "file=$(basename "$OUT")"; echo "stamp=unsigned"; echo "sha256=$(sha256sum "$OUT" | cut -d' ' -f1)"; echo "md5=$(md5sum "$OUT" 2>/dev/null | cut -d' ' -f1)"; echo "bytes=$(wc -c < "$OUT" | tr -d ' ')"; } > "$DIST/handoff-facts.txt"
  fi
  echo "apk: $OUT"
  echo "DONE exit=0"
  exit 0
fi
step 8 "apksigner sign"
SIGN_DIR="${APK_SIGNING_DIR:-$HOME/.nova-android/signing}"
if [ "$OUT_MODE" = "test" ]; then
  # The TEST stamp key: a real seal with a name that cannot be
  # mistaken for the workshop's — its certificate reads
  # "CN=Nova TEST stamp", its fingerprint record stands apart
  # from the built-app key's, and the output file is named
  # -TEST-STAMP.apk. It proves the package seals; it is not,
  # and never claims to be, the workshop signature.
  KS="$SIGN_DIR/nova-test.keystore"
  PASSF="$SIGN_DIR/ks-test.pass"
  FPF="$SIGN_DIR/fingerprint-test.txt"
  KEY_ALIAS="nova-test"
  KEY_DNAME="CN=Nova TEST stamp, O=Nova, C=US"
else
  KS="$SIGN_DIR/nova-app.keystore"
  PASSF="$SIGN_DIR/ks.pass"
  FPF="$SIGN_DIR/fingerprint.txt"
  KEY_ALIAS="nova-app"
  KEY_DNAME="CN=Nova Built App, O=Nova, C=US"
fi
# G-3: keystore/fingerprint asymmetry — exactly one of the pair
# standing is a lost or unverifiable key, never a cue to regenerate
# over it or to proceed without the record.
if [ ! -f "$KS" ] && [ -f "$FPF" ]; then
  fail "fingerprint.txt exists but the built-app keystore is missing: $FPF stands with no $KS — the signing key is lost, and generating a new key would silently break update-installs of every app already built; refusing to sign"
fi
if [ -f "$KS" ] && [ ! -f "$FPF" ]; then
  fail "built-app keystore exists but fingerprint.txt is missing: $KS stands with no $FPF — the key's fingerprint cannot be verified against its record; refusing to sign"
fi
if [ ! -f "$KS" ]; then
  echo "no built-app key yet — generating one in $SIGN_DIR"
  mkdir -p "$SIGN_DIR"; chmod 700 "$SIGN_DIR" || fail "cannot secure signing dir $SIGN_DIR"
  # One machine password, written on TWO lines: apksigner reads the
  # store password and the key password as successive lines from a
  # file: source (a one-line file fails its second read with EOF),
  # while keytool's :file form reads the first line. Same value twice.
  PW="$(head -c 32 /dev/urandom | base64)" || fail "cannot generate key password"
  printf '%s\n%s\n' "$PW" "$PW" > "$PASSF" || fail "cannot write key password file"
  chmod 600 "$PASSF" || fail "cannot set 0600 on $PASSF"
  run "$KEYTOOL" -genkeypair -v \
    -keystore "$KS" -storepass:file "$PASSF" \
    -alias "$KEY_ALIAS" -keypass:file "$PASSF" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "$KEY_DNAME"
  FP="$("$KEYTOOL" -list -v -keystore "$KS" -storepass:file "$PASSF" -alias "$KEY_ALIAS" 2>/dev/null \
        | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1)"
  [ -n "$FP" ] || fail "could not read the new key's SHA-256 fingerprint"
  echo "$FP" > "$FPF"
fi
[ -f "$PASSF" ] || fail "keystore present but its password file is missing: $PASSF"
[ -f "$FPF" ]   || fail "keystore present but fingerprint.txt is missing: $FPF"
ACTUAL_FP="$("$KEYTOOL" -list -v -keystore "$KS" -storepass:file "$PASSF" -alias "$KEY_ALIAS" 2>/dev/null \
             | sed -n 's/^[[:space:]]*SHA256: //p' | head -n 1)"
[ -n "$ACTUAL_FP" ] || fail "could not read the keystore's certificate"
if [ "$ACTUAL_FP" != "$(cat "$FPF")" ]; then
  fail "signing-key fingerprint mismatch: fingerprint.txt says $(cat "$FPF"), the keystore's certificate is $ACTUAL_FP — refusing to sign an APK that could not update-install"
fi
echo "signing key fingerprint (SHA-256): $ACTUAL_FP"
echo "fingerprint short: $(echo "$ACTUAL_FP" | tr -d ':' | cut -c1-8)"
if [ "$OUT_MODE" = "test" ]; then
  OUT="$DIST/$APP_NAME-TEST-STAMP.apk"
else
  OUT="$DIST/$APP_NAME.apk"
fi
run "$JAVA" -cp "$APKSIGNER_JAR" com.android.apksigner.ApkSignerTool sign \
  --ks "$KS" --ks-pass "file:$PASSF" --key-pass "file:$PASSF" \
  --ks-key-alias "$KEY_ALIAS" --v4-signing-enabled false \
  --out "$OUT" "$B/aligned.apk"
[ -f "$OUT" ] || fail "signing produced no APK at $OUT"

# ---------------------------------------------------------------- step 9: verify
step 9 "verify"
run "$JAVA" -cp "$APKSIGNER_JAR" com.android.apksigner.ApkSignerTool \
  verify --verbose --print-certs "$OUT"
run "$ZIPALIGN" -c -P 16 -v 4 "$OUT"
if [ -x "$AAPT2" ]; then BADGE="$("$AAPT2" dump badging "$OUT")" || fail "aapt2 dump badging failed on the finished APK"
elif [ -x "$AAPT" ]; then BADGE="$("$AAPT" dump badging "$OUT")" || fail "aapt dump badging failed on the finished APK"
else fail "no badging tool (aapt2/aapt) available"; fi
echo "$BADGE" | head -n 3
B_PKG="$(echo "$BADGE" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n 1)"
B_VC="$(echo "$BADGE"  | sed -n "s/^package: .*versionCode='\([^']*\)'.*/\1/p" | head -n 1)"
B_VN="$(echo "$BADGE"  | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p" | head -n 1)"
B_MIN="$(echo "$BADGE" | sed -n -e "s/^sdkVersion:'\([^']*\)'.*/\1/p" -e "s/^minSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
B_TG="$(echo "$BADGE"  | sed -n "s/^targetSdkVersion:'\([^']*\)'.*/\1/p" | head -n 1)"
[ "$B_PKG" = "$PKG" ]    || fail "badging mismatch: package is '$B_PKG', manifest says '$PKG'"
[ "$B_VC" = "$VC" ]      || fail "badging mismatch: versionCode is '$B_VC', manifest says '$VC'"
[ "$B_VN" = "$VN" ]      || fail "badging mismatch: versionName is '$B_VN', manifest says '$VN'"
[ "$B_MIN" = "$MINSDK" ] || fail "badging mismatch: minSdk is '$B_MIN', manifest says '$MINSDK'"
[ "$B_TG" = "$TGSDK" ]   || fail "badging mismatch: targetSdk is '$B_TG', manifest says '$TGSDK'"
echo "badging == manifest: package=$B_PKG versionCode=$B_VC versionName=$B_VN minSdk=$B_MIN targetSdk=$B_TG"
if [ "$OUT_MODE" = "test" ]; then
  echo "stamp: TEST — signed with Nova's on-phone TEST key (SHA-256 $ACTUAL_FP). This is NOT the workshop signature; it proves the package seals, nothing more."
fi
run sha256sum "$OUT"
if [ "$ROAD" = "full" ]; then
  { echo "app=$APP_NAME"; echo "package=$PKG"; echo "versionCode=$VC"; echo "versionName=$VN"; echo "minSdk=$MINSDK"; echo "targetSdk=$TGSDK"; echo "file=$(basename "$OUT")"; echo "stamp=$OUT_MODE"; echo "sha256=$(sha256sum "$OUT" | cut -d' ' -f1)"; echo "md5=$(md5sum "$OUT" 2>/dev/null | cut -d' ' -f1)"; echo "bytes=$(wc -c < "$OUT" | tr -d ' ')"; } > "$DIST/handoff-facts.txt"
fi
echo "apk: $OUT"
echo "DONE exit=0"
