#!/usr/bin/env bash
set -euo pipefail

# Usage:
#   scripts/setup_media3_ffmpeg.sh [--ndk <path>] [--abi <api>] [--host <host>] [--decoders "ac3 eac3 dca"]
#
# Defaults:
#   NDK_PATH: $ANDROID_NDK_HOME or $ANDROID_NDK or $ANDROID_HOME/ndk/* (first found)
#   ANDROID_ABI: 30 (must be <= minSdk in app)
#   HOST_PLATFORM: darwin-x86_64 (macOS). Use linux-x86_64 on Linux.
#   DECODERS: wide set by default (can be overridden with --decoders)
#   MEDIA3_DIR: external/media3
#   FFMPEG_SRC_DIR: external/ffmpeg
#
# What it does:
# 1) Clones AndroidX Media3 into external/media3 if missing, and checks out the tag that matches
#    `media3` in gradle/libs.versions.toml (the decoder must match the Maven artifacts)
# 2) Clones FFmpeg 6.0 into external/ffmpeg if missing
# 3) Links FFmpeg src into Media3 decoder_ffmpeg module jni directory
# 4) Runs Media3 build_ffmpeg.sh for all ABIs to produce binaries

ROOT_DIR="$(cd "$(dirname "$0")"/.. && pwd)"
MEDIA3_DIR="${ROOT_DIR}/external/media3"
FFMPEG_SRC_DIR="${ROOT_DIR}/external/ffmpeg"
FFMPEG_MODULE_PATH="${MEDIA3_DIR}/libraries/decoder_ffmpeg/src/main"
JNI_DIR="${FFMPEG_MODULE_PATH}/jni"

# Parse args
NDK_PATH_ARG=""
ABI_ARG=""
HOST_ARG=""
DECODERS_ARG=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --ndk)
      NDK_PATH_ARG="$2"; shift 2;;
    --abi)
      ABI_ARG="$2"; shift 2;;
    --host)
      HOST_ARG="$2"; shift 2;;
    --decoders)
      DECODERS_ARG="$2"; shift 2;;
    *) echo "Unknown arg: $1"; exit 1;;
  esac
done

# Resolve NDK path
resolve_ndk() {
  if [[ -n "${NDK_PATH_ARG}" ]]; then echo "${NDK_PATH_ARG}"; return; fi
  if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then echo "${ANDROID_NDK_HOME}"; return; fi
  if [[ -n "${ANDROID_NDK:-}" ]]; then echo "${ANDROID_NDK}"; return; fi
  if [[ -n "${ANDROID_HOME:-}" ]] && [[ -d "${ANDROID_HOME}/ndk" ]]; then
    # pick the latest
    ls -1d "${ANDROID_HOME}/ndk"/* 2>/dev/null | sort -V | tail -n1
    return
  fi
  if [[ -n "${ANDROID_SDK_ROOT:-}" ]] && [[ -d "${ANDROID_SDK_ROOT}/ndk" ]]; then
    ls -1d "${ANDROID_SDK_ROOT}/ndk"/* 2>/dev/null | sort -V | tail -n1
    return
  fi
  echo "" # not found
}

NDK_PATH="$(resolve_ndk)"
ANDROID_ABI="${ABI_ARG:-30}"
HOST_PLATFORM="${HOST_ARG:-darwin-x86_64}"
# Default decoder set. Notes on surround-relevant formats:
#   ac3    — Dolby Digital (legacy 5.1 in older streams / DVDs)
#   eac3   — Dolby Digital Plus (the format Netflix/Disney+/most modern 5.1+ HEVC streams use)
#   dca    — DTS (Coherent Acoustics, BluRay/MKV rips)
#   truehd — Dolby TrueHD (BluRay lossless)
#   mlp    — Meridian Lossless Packing (BluRay lossless base)
#   alac   — Apple Lossless
# Without eac3/truehd/mlp the player goes silent on most modern movie containers.
ENABLED_DECODERS=( ${DECODERS_ARG:-"ac3 eac3 dca truehd mlp aac mp3 vorbis opus flac alac ape wmapro wmav1 wmav2 wmalossless pcm_s16le pcm_s24le pcm_s32le pcm_f32le atrac3 atrac3p"} )

if [[ -z "${NDK_PATH}" ]]; then
  echo "ERROR: Android NDK not found. Provide with --ndk or set ANDROID_NDK_HOME." >&2
  exit 2
fi

echo "ROOT_DIR=${ROOT_DIR}"
echo "NDK_PATH=${NDK_PATH}"
echo "ANDROID_ABI=${ANDROID_ABI}"
echo "HOST_PLATFORM=${HOST_PLATFORM}"
echo "DECODERS=${ENABLED_DECODERS[*]}"

# 1) Clone Media3 and check out the tag matching the version catalog
MEDIA3_VERSION="$(sed -n 's/^media3 *= *"\([^"]*\)".*/\1/p' "${ROOT_DIR}/gradle/libs.versions.toml")"
if [[ -z "${MEDIA3_VERSION}" ]]; then
  echo "ERROR: media3 version not found in gradle/libs.versions.toml" >&2
  exit 2
fi
# An uninitialised submodule is an empty directory, so test for .git rather than for the directory.
if [[ ! -e "${MEDIA3_DIR}/.git" ]]; then
  echo "Cloning AndroidX Media3 into ${MEDIA3_DIR}..."
  mkdir -p "${ROOT_DIR}/external"
  git clone https://github.com/androidx/media.git "${MEDIA3_DIR}"
else
  echo "Media3 already present at ${MEDIA3_DIR}"
fi
if ! git -C "${MEDIA3_DIR}" rev-parse -q --verify "refs/tags/${MEDIA3_VERSION}" >/dev/null; then
  # The submodule is a shallow clone, so fetch just the tag that is needed.
  git -C "${MEDIA3_DIR}" fetch --depth 1 origin "refs/tags/${MEDIA3_VERSION}:refs/tags/${MEDIA3_VERSION}"
fi
echo "Checking out Media3 ${MEDIA3_VERSION}..."
if ! git -C "${MEDIA3_DIR}" checkout "refs/tags/${MEDIA3_VERSION}"; then
  echo "ERROR: checkout failed. Step 3.5 below patches files in ${MEDIA3_DIR}, and git keeps them" >&2
  echo "       when the version changes. Look at 'git status' there, discard the patches and rerun." >&2
  exit 1
fi

# 2) Clone FFmpeg 6.0
if [[ ! -e "${FFMPEG_SRC_DIR}/.git" ]]; then
  echo "Cloning FFmpeg 6.0 into ${FFMPEG_SRC_DIR}..."
  mkdir -p "${ROOT_DIR}/external"
  # Use GitHub mirror for reliability
  git clone https://github.com/FFmpeg/FFmpeg "${FFMPEG_SRC_DIR}"
  (cd "${FFMPEG_SRC_DIR}" && git checkout release/6.0)
else
  echo "FFmpeg already present at ${FFMPEG_SRC_DIR}"
fi

# 3) Link FFmpeg into Media3 decoder module
mkdir -p "${JNI_DIR}"
if [[ ! -e "${JNI_DIR}/ffmpeg" ]]; then
  ln -s "${FFMPEG_SRC_DIR}" "${JNI_DIR}/ffmpeg"
  echo "Linked ${FFMPEG_SRC_DIR} -> ${JNI_DIR}/ffmpeg"
else
  echo "Symlink already exists: ${JNI_DIR}/ffmpeg"
fi

# 3.5) Ensure the decoder_ffmpeg module has the flags we depend on. These used to live as
#      uncommitted local edits to the media3 submodule, so a clean checkout (CI) silently produced a
#      NON-functional FFmpeg → AC-3 / E-AC-3 / DTS played as "no audio". Apply them idempotently here
#      so local and CI builds are identical:
#        - build_ffmpeg.sh: --disable-iconv  (host libiconv must not leak into the Android build)
#        - CMakeLists.txt:  16 KB ELF alignment (Play requirement) + allow libc-resolved undefined
#          symbols (FFmpeg 6.0 references stderr/stdout, which are inline on recent bionic)
BUILD_FFMPEG_SH="${JNI_DIR}/build_ffmpeg.sh"
CMAKELISTS="${JNI_DIR}/CMakeLists.txt"
if ! grep -q -- "--disable-iconv" "${BUILD_FFMPEG_SH}"; then
  perl -pi -e 's{--disable-doc}{--disable-doc\n    --disable-iconv}' "${BUILD_FFMPEG_SH}"
  echo "Patched build_ffmpeg.sh: --disable-iconv"
fi
if ! grep -q "max-page-size=16384" "${CMAKELISTS}"; then
  printf '\n# 16 KB ELF alignment (Google Play 16 KB page-size requirement)\ntarget_link_options(ffmpegJNI PRIVATE "-Wl,-z,max-page-size=16384")\n' >> "${CMAKELISTS}"
  echo "Patched CMakeLists.txt: -Wl,-z,max-page-size=16384"
fi
if ! grep -q "allow-shlib-undefined" "${CMAKELISTS}"; then
  printf '\n# Allow unresolved libc symbols (e.g. stderr) to bind at runtime (FFmpeg 6.0 + recent NDK)\ntarget_link_options(ffmpegJNI PRIVATE "-Wl,--allow-shlib-undefined")\n' >> "${CMAKELISTS}"
  echo "Patched CMakeLists.txt: -Wl,--allow-shlib-undefined"
fi

# 4) Build FFmpeg via Media3 script
pushd "${JNI_DIR}" >/dev/null
  echo "Building FFmpeg via build_ffmpeg.sh..."
  ./build_ffmpeg.sh \
    "${FFMPEG_MODULE_PATH}" \
    "${NDK_PATH}" \
    "${HOST_PLATFORM}" \
    "${ANDROID_ABI}" \
    "${ENABLED_DECODERS[@]}"
popd >/dev/null

echo "Done. Now you can build the app: ./gradlew :app:assemblePlayDebug"
