#!/usr/bin/env bash
set -euo pipefail

log() { echo "[$(date +%H:%M:%S)] $*"; }

PATCHES_DIR="/build/revanced-patches"
CLI_JAR="/build/revanced-cli.jar"

# ─────────────────────────────────────────────────────────
# 1. Inject custom patch into revanced-patches source tree
# ─────────────────────────────────────────────────────────

# Bytecode patch (Kotlin) → patches module
PATCH_DST="${PATCHES_DIR}/patches/src/main/kotlin/app/revanced/patches/instagram/direct/viewonce"
mkdir -p "$PATCH_DST"
cp /input/patch-src/Fingerprints.kt         "$PATCH_DST/"
cp /input/patch-src/PersistViewOnceMediaPatch.kt "$PATCH_DST/"
log "Bytecode patch → $PATCH_DST"

# Extension (Java) → extensions module
# Detect the correct sub-module (shared / instagram / first available)
EXT_PKG="app/revanced/extension/instagram/direct/viewonce"
for candidate in shared instagram; do
    if [ -d "${PATCHES_DIR}/extensions/${candidate}/src/main/java" ]; then
        EXT_DST="${PATCHES_DIR}/extensions/${candidate}/src/main/java/${EXT_PKG}"
        break
    fi
done
if [ -z "${EXT_DST:-}" ]; then
    # Fallback: first extensions sub-module that has src/main/java
    EXT_MODULE=$(find "${PATCHES_DIR}/extensions" -maxdepth 2 -path "*/src/main/java" -type d | head -1)
    EXT_DST="${EXT_MODULE}/${EXT_PKG}"
fi
mkdir -p "$EXT_DST"
cp /input/patch-src/PersistViewOnceMediaPatch.java "$EXT_DST/"
log "Extension      → $EXT_DST"

# ─────────────────────────────────────────────────────────
# 2. Build patches bundle (.rvp)
# ─────────────────────────────────────────────────────────

log "Building revanced-patches (this may take a while on first run)..."
cd "$PATCHES_DIR"
./gradlew --no-daemon assemble 2>&1 | tail -30

RVP=$(find "$PATCHES_DIR" -path "*/build/*.rvp" -type f | head -1)
if [ -z "$RVP" ]; then
    log "ERROR: no .rvp produced by build"
    log "Check build output above for compilation errors."
    log "Common cause: gettingFirstMethodDeclaratively / classDef not in this patcher version."
    exit 1
fi
log "Built → $RVP"

# ─────────────────────────────────────────────────────────
# 3. Download APK if not present, then locate keystore
# ─────────────────────────────────────────────────────────

INSTAGRAM_VERSION="${INSTAGRAM_VERSION:-416.0.0.47.66}"

APK=$(find /input/apk -maxdepth 1 -name "*.apk" ! -name "*-patched*" 2>/dev/null | head -1)
if [ -z "$APK" ]; then
    log "No APK found in /input/apk — downloading Instagram v${INSTAGRAM_VERSION} via apkeep..."
    mkdir -p /input/apk
    apkeep -a "com.instagram.android@${INSTAGRAM_VERSION}" -d apk-pure /input/apk
    APK=$(find /input/apk -maxdepth 1 -name "*.apk" ! -name "*-patched*" | head -1)
    [ -z "$APK" ] && { log "ERROR: apkeep download failed"; exit 1; }
fi
log "Input APK → $APK"

KS_ARGS=()
KS=$(find /input -maxdepth 2 \( -name "*.keystore" -o -name "*.jks" \) | head -1)
if [ -n "${KS:-}" ]; then
    KS_ARGS+=(--keystore "$KS")
    log "Keystore  → $KS"
fi

# ─────────────────────────────────────────────────────────
# 4. Detect CLI flag names (--include vs --enable)
# ─────────────────────────────────────────────────────────

CLI_HELP=$(java -jar "$CLI_JAR" patch --help 2>&1 || true)

if echo "$CLI_HELP" | grep -qE -- '--enable\b'; then
    ENABLE_FLAG="--enable"
elif echo "$CLI_HELP" | grep -qE -- '--include\b'; then
    ENABLE_FLAG="--include"
else
    ENABLE_FLAG="--include"
fi

if echo "$CLI_HELP" | grep -qE -- '--patches\b'; then
    # CLI v6+: -p/--patches for bundle, -b is bypass-verification
    BUNDLE_FLAG="--patches"
    BYPASS_FLAG="-b"
elif echo "$CLI_HELP" | grep -qE -- '--patch-bundle\b'; then
    # CLI v5: --patch-bundle / -b for bundle
    BUNDLE_FLAG="--patch-bundle"
    BYPASS_FLAG=""
else
    BUNDLE_FLAG="--patch-bundle"
    BYPASS_FLAG=""
fi

# ─────────────────────────────────────────────────────────
# 5. Patch the APK (default patches + custom)
# ─────────────────────────────────────────────────────────

PATCH_NAME="${PATCH_NAME:-Persist view-once media}"
OUTPUT="/output/instagram-patched.apk"
mkdir -p /output

log "Patching: \"Hide ads\" + \"${PATCH_NAME}\" (exclusive) ..."

java -jar "$CLI_JAR" patch \
    "$BUNDLE_FLAG" "$RVP" \
    ${BYPASS_FLAG:+"$BYPASS_FLAG"} \
    --exclusive \
    "$ENABLE_FLAG" "Hide ads" \
    "$ENABLE_FLAG" "$PATCH_NAME" \
    "${KS_ARGS[@]}" \
    --out "$OUTPUT" \
    "$APK"

# ─────────────────────────────────────────────────────────
# 6. Copy .rvp bundle to output (for ReVanced Manager users)
# ─────────────────────────────────────────────────────────

cp "$RVP" /output/
log "RVP bundle → /output/$(basename "$RVP")"

log "Done → $OUTPUT"
