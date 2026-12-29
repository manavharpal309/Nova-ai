#!/data/data/com.termux/files/usr/bin/bash
# Nova real APK build script.
# Invoked by the Nova app through Termux RUN_COMMAND, or manually from Termux.
# It runs the real Gradle build, verifies the freshly produced APK (timestamp,
# signature, package and version) and prints machine-readable NOVA_BUILD_* lines.
set -u

HOME_DIR="/data/data/com.termux/files/home"
PREFIX_DIR="/data/data/com.termux/files/usr"
export HOME="$HOME_DIR"
export PREFIX="$PREFIX_DIR"
export JAVA_HOME="$PREFIX_DIR/lib/jvm/java-17-openjdk"
export ANDROID_HOME="$HOME_DIR/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PREFIX_DIR/bin:$PREFIX_DIR/glibc/bin:/system/bin:/vendor/bin"
export TMPDIR="$PREFIX_DIR/tmp"
export GRADLE_USER_HOME="$HOME_DIR/.gradle"

PROJECT_DIR="$HOME_DIR/nova"
TASK="${1:-assembleRelease}"
case "$TASK" in
    assembleRelease)
        APK_SUBDIR="release"
        APK_NAME="app-release.apk"
        OUT_SUFFIX=""
        ;;
    assembleDebug)
        APK_SUBDIR="debug"
        APK_NAME="app-debug.apk"
        OUT_SUFFIX="-debug"
        ;;
    *)
        echo "NOVA_BUILD_STATUS=FAILED"
        echo "NOVA_BUILD_ERROR=Unsupported task: $TASK (use assembleRelease or assembleDebug)"
        exit 2
        ;;
esac

if [ ! -d "$PROJECT_DIR" ] || [ ! -f "$PROJECT_DIR/gradlew" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_ERROR=Gradle project not found at $PROJECT_DIR"
    exit 2
fi

cd "$PROJECT_DIR" || exit 2
mkdir -p "$HOME_DIR/.cache" "$HOME_DIR/downloads"

BUILD_START=$(date +%s)
STAMP=$(date +%Y%m%d-%H%M%S)
LOG_FILE="$HOME_DIR/.cache/nova-build-$TASK-$STAMP.log"
APK_DIR="$PROJECT_DIR/app/build/outputs/apk/$APK_SUBDIR"
APK_PATH="$APK_DIR/$APK_NAME"
META_PATH="$APK_DIR/output-metadata.json"

# Remove the previous APK first so Gradle is forced to produce a fresh one.
# This also prevents a stale APK from being reported as a new build.
rm -f "$APK_PATH" "$APK_PATH.idsig" "$META_PATH"

echo "NOVA_BUILD_STARTED task=$TASK"
echo "NOVA_BUILD_LOG=$LOG_FILE"

AAPT2_ARGS=()
if [ -x "$PREFIX_DIR/bin/aapt2" ]; then
    AAPT2_ARGS=("-Pandroid.aapt2FromMavenOverride=$PREFIX_DIR/bin/aapt2")
fi
./gradlew "$TASK" --console=plain --stacktrace "${AAPT2_ARGS[@]}" >"$LOG_FILE" 2>&1
GRADLE_RC=$?
BUILD_END=$(date +%s)
DURATION=$((BUILD_END - BUILD_START))

BUILD_TOOLS=""
for d in "$ANDROID_HOME"/build-tools/*; do
    if [ -d "$d" ]; then
        BUILD_TOOLS="$d"
    fi
done

if [ "$GRADLE_RC" -ne 0 ]; then
    echo "--- last 80 lines of Gradle log ---"
    tail -n 80 "$LOG_FILE"
    echo "--- end of Gradle log ---"
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=gradle"
    echo "NOVA_BUILD_EXIT_CODE=$GRADLE_RC"
    echo "NOVA_BUILD_TASK=$TASK"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    echo "NOVA_BUILD_SECONDS=$DURATION"
    exit "$GRADLE_RC"
fi

if [ ! -s "$APK_PATH" ]; then
    echo "--- last 40 lines of Gradle log ---"
    tail -n 40 "$LOG_FILE"
    echo "--- end of Gradle log ---"
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-missing"
    echo "NOVA_BUILD_ERROR=Gradle exited 0 but APK was not created at $APK_PATH"
    echo "NOVA_BUILD_EXIT_CODE=3"
    echo "NOVA_BUILD_TASK=$TASK"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    echo "NOVA_BUILD_SECONDS=$DURATION"
    exit 3
fi

# Freshness check: the APK must be written during this build.
APK_MTIME=$(stat -c %Y "$APK_PATH" 2>/dev/null || echo 0)
if [ "$APK_MTIME" -lt "$BUILD_START" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-stale"
    echo "NOVA_BUILD_ERROR=APK timestamp ($APK_MTIME) is older than build start ($BUILD_START)"
    echo "NOVA_BUILD_EXIT_CODE=4"
    echo "NOVA_BUILD_TASK=$TASK"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 4
fi

# Signature verification with Android build-tools apksigner.
APKSIGNER="$BUILD_TOOLS/apksigner"
if [ ! -x "$APKSIGNER" ]; then
    APKSIGNER=$(command -v apksigner 2>/dev/null || true)
fi
if [ -z "$APKSIGNER" ] || [ ! -x "$APKSIGNER" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apksigner-missing"
    echo "NOVA_BUILD_ERROR=apksigner is not available in Android build-tools"
    echo "NOVA_BUILD_EXIT_CODE=5"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 5
fi
SIGN_OUT=$("$APKSIGNER" verify --verbose "$APK_PATH" 2>&1)
SIGN_RC=$?
if [ "$SIGN_RC" -ne 0 ]; then
    echo "$SIGN_OUT" | tail -n 20
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-signature"
    echo "NOVA_BUILD_ERROR=APK signature verification failed"
    echo "NOVA_BUILD_EXIT_CODE=5"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 5
fi

# Read package name and version straight from the built APK.
AAPT2="$BUILD_TOOLS/aapt2"
if [ ! -x "$AAPT2" ]; then
    AAPT2=$(command -v aapt2 2>/dev/null || true)
fi
PKG_NAME="unknown"
VERSION_NAME="unknown"
VERSION_CODE="0"
if [ -n "$AAPT2" ] && [ -x "$AAPT2" ]; then
    BADGING=$("$AAPT2" dump badging "$APK_PATH" 2>/dev/null | head -n 1)
    PKG_NAME=$(printf '%s' "$BADGING" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    VERSION_CODE=$(printf '%s' "$BADGING" | sed -n "s/.* versionCode='\([^']*\)'.*/\1/p")
    VERSION_NAME=$(printf '%s' "$BADGING" | sed -n "s/.* versionName='\([^']*\)'.*/\1/p")
fi
if [ -z "$VERSION_NAME" ]; then VERSION_NAME="unknown"; fi
if [ -z "$VERSION_CODE" ]; then VERSION_CODE="0"; fi
if [ -z "$PKG_NAME" ]; then PKG_NAME="unknown"; fi

EXPECTED_NAME=$(sed -n "s/^[[:space:]]*versionName[[:space:]]*['\"]\([^'\"]*\)['\"].*/\1/p" "$PROJECT_DIR/app/build.gradle" | head -n 1)
EXPECTED_CODE=$(sed -n "s/^[[:space:]]*versionCode[[:space:]]*\([0-9][0-9]*\).*/\1/p" "$PROJECT_DIR/app/build.gradle" | head -n 1)

if [ "$PKG_NAME" != "com.nova.live" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-package"
    echo "NOVA_BUILD_ERROR=Unexpected package name in APK: $PKG_NAME"
    echo "NOVA_BUILD_EXIT_CODE=6"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 6
fi
if [ -n "$EXPECTED_NAME" ] && [ "$VERSION_NAME" != "$EXPECTED_NAME" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-version"
    echo "NOVA_BUILD_ERROR=APK versionName '$VERSION_NAME' does not match build.gradle '$EXPECTED_NAME'"
    echo "NOVA_BUILD_EXIT_CODE=6"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 6
fi
if [ -n "$EXPECTED_CODE" ] && [ "$VERSION_CODE" != "$EXPECTED_CODE" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=apk-version"
    echo "NOVA_BUILD_ERROR=APK versionCode '$VERSION_CODE' does not match build.gradle '$EXPECTED_CODE'"
    echo "NOVA_BUILD_EXIT_CODE=6"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 6
fi

OUT_APK="$HOME_DIR/nova-${VERSION_NAME}${OUT_SUFFIX}.apk"
cp -f "$APK_PATH" "$OUT_APK" || exit 7
cp -f "$APK_PATH" "$HOME_DIR/downloads/nova-${VERSION_NAME}${OUT_SUFFIX}.apk" 2>/dev/null || true
chmod 644 "$OUT_APK" 2>/dev/null || true

APK_SIZE=$(stat -c %s "$APK_PATH")
APK_SHA=$(sha256sum "$APK_PATH" | awk '{print $1}')
OUT_SHA=$(sha256sum "$OUT_APK" | awk '{print $1}')
if [ "$APK_SHA" != "$OUT_SHA" ]; then
    echo "NOVA_BUILD_STATUS=FAILED"
    echo "NOVA_BUILD_STAGE=copy-verify"
    echo "NOVA_BUILD_ERROR=Copied APK checksum does not match built APK"
    echo "NOVA_BUILD_EXIT_CODE=7"
    echo "NOVA_BUILD_LOG=$LOG_FILE"
    exit 7
fi

echo "--- last 15 lines of Gradle log ---"
tail -n 15 "$LOG_FILE"
echo "--- end of Gradle log ---"
echo "NOVA_BUILD_STATUS=OK"
echo "NOVA_BUILD_STAGE=done"
echo "NOVA_BUILD_TASK=$TASK"
echo "NOVA_BUILD_EXIT_CODE=0"
echo "NOVA_BUILD_PACKAGE=$PKG_NAME"
echo "NOVA_BUILD_VERSION_NAME=$VERSION_NAME"
echo "NOVA_BUILD_VERSION_CODE=$VERSION_CODE"
echo "NOVA_BUILD_APK=$OUT_APK"
echo "NOVA_BUILD_APK_BUILT=$APK_PATH"
echo "NOVA_BUILD_APK_SIZE=$APK_SIZE"
echo "NOVA_BUILD_APK_SHA256=$APK_SHA"
echo "NOVA_BUILD_LOG=$LOG_FILE"
echo "NOVA_BUILD_SECONDS=$DURATION"
echo "NOVA_BUILD_FINISHED_AT=$(date '+%Y-%m-%d %H:%M:%S')"
exit 0
