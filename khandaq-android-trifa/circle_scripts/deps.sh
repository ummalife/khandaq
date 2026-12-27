#! /bin/bash



echo "starting ..."

START_TIME=$SECONDS

## ----------------------
numcpus_=$(nproc)
quiet_=1
full="1"
download_full="1"
build_yasm="1"
## ----------------------

## ----------------------
_FFMPEG_VERSION_="n6.0"
_OPUS_VERSION_="v1.3.1"
# KHANDAQ (audit #8, corrected 2026-08-23): pinned libvpx v1.8.0 (2019) predates four CVEs. We BACKPORT
# the one that is actually reachable and leave the rest, for reasons measured rather than assumed:
#
# UPGRADING IS A TOOLCHAIN MIGRATION, NOT A VERSION BUMP. This comment used to say 1.14.1 removed the
# `--sdk-path=` configure flag. It was earlier than that: in v1.13.1 the whole `android*` branch of
# build/make/configure.sh is already a four-line stub, `sdk_path` appears nowhere in it, and the
# GCC-standalone-toolchain discovery this script depends on is gone. Checked by clone, not by memory —
# 1.8.0 has eight `sdk_path` references, 1.13.1 has none outside Darwin. The arm64 vpx-android configure
# patch also fails on 1.13.1 (one hunk rejected, one already upstream). So any bump means moving libvpx —
# and, for ABI consistency, the ffmpeg/x264/opus/sodium/toxcore built beside it — off NDK r13b onto a
# modern clang NDK. That is a project, and it is not justified by the list below.
#
# (see the 4 libvpx-clone sites below applying patches/khandaq-libvpx-cve-2024-5197.patch):
#   * CVE-2024-5197 — integer overflow in vpx_img_alloc()/vpx_img_wrap() from large d_w/d_h. The DECODER
#     allocates output buffers sized from the (attacker-controlled) decoded frame dims -> under-alloc ->
#     heap overflow. IN threat model -> BACKPORTED (dimension guard).
#   * CVE-2023-5217 — VP8 ENCODER heap overflow via mid-encode thread-count/resize config changes. Our
#     toxav encoder runs a fixed local config; a remote peer cannot drive it -> NOT in our threat model ->
#     deliberately NOT backported (an encoder patch would add risk for no benefit here).
#   * CVE-2023-44488 / CVE-2023-6349 — both VP9 ENCODER, and both about encoding a frame larger than the
#     configured size. Worth stating plainly because a 2026 review reported them as decoder bugs
#     "reachable from a video call" and that is wrong: NVD says "related to encoding" and "Encoding a
#     frame that has larger dimensions than the originally configured size". The encode dimensions here
#     come from the LOCAL capture — toxav_video_send_frame(av, call, frame.width, frame.height, ...) in
#     the client (coreav.cpp), with the encoder reconfigured to those same dimensions immediately before
#     encoding (toxav.c) — so the "frame bigger than configured" state cannot be produced by a peer.
#     Same conclusion as CVE-2023-5217, and for the same reason -> NOT in our threat model.
# Needs a CI 4-ABI native .so rebuild (android-native-so.yml) for the patch to take effect; the shipped
# app uses the PREBUILT .so, so this file does not change what ships today, only the next native rebuild.
_VPX_VERSION_="v1.8.0"
_LIBSODIUM_VERSION_="1.0.18"
_X264_VERSION_="31e19f92f00c7003fa115047ce50978bc98c3a0d"
_ANDROID_SDK_TOOLS="7583922"
_ANDROID_DSK_HASH_="124f2d5115eee365df6cf3228ffbca6fc3911d16f8025bebd5b1c6e2fcfa7faf"

_ANDROID_NDK_FILE_="android-ndk-r13b-linux-x86_64.zip"
_ANDROID_NDK_HASH_="3524d7f8fca6dc0d8e7073a7ab7f76888780a22841a6641927123146c3ffd29c"
_ANDROID_NDK_UNPACKDIR_="android-ndk-r13b"

#_ANDROID_NDK_FILE_="android-ndk-r20b-linux-x86_64.zip"
#_ANDROID_NDK_HASH_="8381c440fe61fcbb01e209211ac01b519cd6adf51ab1c2281d5daad6ca4c8c8c"
#_ANDROID_NDK_UNPACKDIR_="android-ndk-r20b"

#_ANDROID_NDK_FILE_="android-ndk-r21e-linux-x86_64.zip"
#_ANDROID_NDK_HASH_="ad7ce5467e18d40050dc51b8e7affc3e635c85bd8c59be62de32352328ed467e"
#_ANDROID_NDK_UNPACKDIR_="android-ndk-r21e"

_ANDOIRD_CMAKE_VER_="3.10.2.4988404"

# KHANDAQ (audit): supply-chain pins for everything fetched over the network below.
# The refs used above are TAGS or (for libsodium) a BRANCH -- both mutable upstream. Pin the exact commit
# each ref resolved to at audit time and verify it after every clone (khq_verify_git_commit), so a moved
# tag or a force-push fails the build loudly instead of silently changing the .so we ship to Play.
_YASM_COMMIT_="ba463d3c26c0ece2e797b8d6381b161633b5971a"          # tag v1.3.0
_FFMPEG_COMMIT_="ea3d24bbe3c58b171e55fe2151fc7ffaca3ab3d2"        # tag n6.0
_VPX_COMMIT_="b85ac11737430a7f600ac4efb643d4833afd7428"           # tag v1.8.0
_OPUS_COMMIT_="e85ed7726db5d677c9c0677298ea0cb9c65bdd23"          # tag v1.3.1
# NOTE: libsodium "1.0.18" is refs/heads/1.0.18 -- a BRANCH, not a tag. Fully mutable, so this pin matters.
_LIBSODIUM_COMMIT_="45b09a607d596e40adbff9ab812e47d85175c053"     # branch 1.0.18 (== tag 1.0.18-FINAL)

# KHANDAQ (audit): gas-preprocessor.pl used to be fetched from the mutable `master` branch with no integrity
# check and installed executable into the build container -- whoever controls that branch controls code that
# builds the .so shipping to Play. Pinned to the commit master pointed at when audited; the bytes are
# identical to what CI was already fetching, so this changes nothing about what builds today.
_GAS_PREPROCESSOR_COMMIT_="d09971fad329d32df19f5bbafe88cf2f0ed04ed7"
_GAS_PREPROCESSOR_HASH_="78ad06351ac8be513fb6e6291d9bb8f667899625c2649093e3b08f59fae950a2"
# vpx-android arm64 configure patch: URL is already commit-pinned; the sha256 gate covers a hostile
# mirror/redirect serving different bytes for that same URL.
_VPX_ANDROID_PATCH_HASH_="4a2f4ac18136b794294fc9c8f32aafd697f7709710945705f641eb4959a25110"
## ----------------------

# export ASAN_CLANG_FLAGS=" -fsanitize=address -fno-omit-frame-pointer -fno-optimize-sibling-calls "
export ASAN_CLANG_FLAGS=" "

## set this to make c-toxcore log more verbose -------------
# KHANDAQ (power, task 10): WARNING and up only (0 TRACE, 1 DEBUG, 2 INFO, 3 WARNING, 4 ERROR). At 1 every toxcore
# debug line was formatted and handed over JNI as three Java strings, on the tox_iterate thread, to
# MainActivity.android_tox_log_cb_method, which drops it (CTOXCORE_NATIVE_LOGGING is a compile-time false).
# Set 1 for a local debugging build only.
export DEBUG_TOXCORE_LOGGING=" -DMIN_LOGGER_LEVEL=3 "
## set this to make c-toxcore log more verbose -------------

#_HOME2_=$(dirname $0)
#export _HOME2_
#_HOME_=$(cd $_HOME2_;pwd)
#export _HOME_

_HOME_="/root/work/"
export _HOME_
echo "_HOME_=$_HOME_"

export WRKSPACEDIR="$_HOME_""/workspace/"
export CIRCLE_ARTIFACTS="$_HOME_""/artefacts/"
mkdir -p $WRKSPACEDIR
mkdir -p $CIRCLE_ARTIFACTS

mkdir -p .android && touch ~/.android/repositories.cfg

export qqq=""

if [ "$quiet_""x" == "1x" ]; then
	export qqq=" -qq "
fi


redirect_cmd() {
    if [ "$quiet_""x" == "1x" ]; then
        "$@" > /dev/null 2>&1
    else
        "$@"
    fi
}


# KHANDAQ (audit): $1 = checked-out repo dir, $2 = pinned full sha1.
# Cloning by tag/branch only pins a NAME; this pins the content. Fail the whole build on mismatch --
# never fall back and never continue with an unexpected commit.
khq_verify_git_commit() {
    have_commit_=$(git -C "$1" rev-parse HEAD 2>/dev/null)
    if [ "$have_commit_" != "$2" ]; then
        echo "FATAL: $1 is at commit '$have_commit_' but '$2' is pinned -- refusing to build"
        exit 1
    fi
    echo "pinned commit OK: $1 $2"
}


echo "installing system packages ..."
export DEBIAN_FRONTEND=noninteractive

redirect_cmd apt-get update $qqq

redirect_cmd apt-get install $qqq -y --force-yes lsb-release
system__=$(lsb_release -i|cut -d ':' -f2|sed -e 's#\s##g')
version__=$(lsb_release -r|cut -d ':' -f2|sed -e 's#\s##g')
echo "compiling on: $system__ $version__"

echo "installing more system packages ..."

redirect_cmd apt-get install $qqq -y --force-yes wget
redirect_cmd apt-get install $qqq -y --force-yes git
redirect_cmd apt-get install $qqq -y --force-yes curl

redirect_cmd apt-get install $qqq -y --force-yes python-software-properties
redirect_cmd apt-get install $qqq -y --force-yes software-properties-common


pkgs="
    unzip
    zip
    automake
    autotools-dev
    build-essential
    check
    checkinstall
    libtool
    libfreetype6-dev
    libopus-dev
    fontconfig-config
    libfontconfig1-dev
    pkg-config
    openjdk-11-jdk
"

for i in $pkgs ; do
    echo "apt-get install -y --force-yes $i"
    redirect_cmd apt-get install $qqq -y --force-yes $i
done


# KHANDAQ (audit): commit-pinned + sha256-gated, and only made executable AFTER it verifies.
wget "https://raw.githubusercontent.com/libav/gas-preprocessor/$_GAS_PREPROCESSOR_COMMIT_/gas-preprocessor.pl" \
    -O /usr/bin/gas-preprocessor.pl || exit 1
echo "$_GAS_PREPROCESSOR_HASH_"'  /usr/bin/gas-preprocessor.pl' \
    > /tmp/gas-preprocessor.pl.sha256
sha256sum -c /tmp/gas-preprocessor.pl.sha256 || exit 1
chmod a+rx /usr/bin/gas-preprocessor.pl


export ORIG_PATH_=$PATH


echo ""
echo ""
echo "--------------------------------"
echo "clang version:"
c++ --version
echo "--------------------------------"
echo "java version:"
java -version
echo "--------------------------------"
echo ""
echo ""


#### ARM build ###############################################


echo $_HOME_

export _SRC_=$_HOME_/build/
export _INST_=$_HOME_/inst/

echo $_SRC_
echo $_INST_

rm -Rf $_SRC_
rm -Rf $_INST_

mkdir -p $_SRC_
mkdir -p $_INST_


export _SDK_="$_INST_/sdk"
export _NDK_="$_INST_/ndk/"
export _BLD_="$_SRC_/build/"
export _CPUS_=$numcpus_

export _toolchain_="$_INST_/toolchains/"
export _s_="$_SRC_/"
export CF2=" -ftree-vectorize "
export CF3=" -funsafe-math-optimizations -ffast-math "
# ---- arm -----
export AND_TOOLCHAIN_ARCH="arm"
export AND_TOOLCHAIN_ARCH2="arm-linux-androideabi"
export AND_PATH="$_toolchain_/arm-linux-androideabi/bin:$ORIG_PATH_"
export AND_PKG_CONFIG_PATH="$_toolchain_/arm-linux-androideabi/sysroot/usr/lib/pkgconfig"
export AND_CC="$_toolchain_/arm-linux-androideabi/bin/arm-linux-androideabi-clang"
export AND_AS="$_toolchain_/arm-linux-androideabi/bin/arm-linux-androideabi-as"
export AND_GCC="$_toolchain_/arm-linux-androideabi/bin/arm-linux-androideabi-clang"
export AND_CXX="$_toolchain_/arm-linux-androideabi/bin/arm-linux-androideabi-clang++"
export AND_READELF="$_toolchain_/arm-linux-androideabi/bin/arm-linux-androideabi-readelf"
export AND_ARTEFACT_DIR="arm"

echo "-------------------------------------------------------"
echo $_toolchain_
echo "-------------------------------------------------------"
echo $AND_PATH
echo "-------------------------------------------------------"
echo $AND_CC
echo "-------------------------------------------------------"
echo $AND_AS
echo "-------------------------------------------------------"
echo $AND_GCC
echo "-------------------------------------------------------"
echo $AND_CXX
echo "-------------------------------------------------------"

export PATH="$_SDK_"/tools/bin:$ORIG_PATH_

export ANDROID_NDK_HOME="$_NDK_"
export ANDROID_HOME="$_SDK_"


sdkmanager()
{
    command ${_SDK_}/tools/bin/sdkmanager --sdk_root=${_SDK_}/tools "$@"
}
type -a sdkmanager

mkdir -p $_toolchain_
mkdir -p $AND_PKG_CONFIG_PATH
mkdir -p $WRKSPACEDIR

if [ "$full""x" == "1x" ]; then

    if [ "$download_full""x" == "1x" ]; then
        cd $WRKSPACEDIR
        redirect_cmd curl https://dl.google.com/android/repository/commandlinetools-linux-${_ANDROID_SDK_TOOLS}_latest.zip -o sdk.zip

        cd $WRKSPACEDIR
        # redirect_cmd curl http://dl.google.com/android/repository/android-ndk-r13b-linux-x86_64.zip -o android-ndk-r13b-linux-x86_64.zip
        redirect_cmd curl https://dl.google.com/android/repository/"$_ANDROID_NDK_FILE_" -o ndk.zip
    fi

    cd $WRKSPACEDIR
    # --- verfiy SDK package ---
    echo "$_ANDROID_DSK_HASH_"'  sdk.zip' \
        > sdk.zip.sha256
    sha256sum -c sdk.zip.sha256 || exit 1
    # --- verfiy SDK package ---
    redirect_cmd unzip sdk.zip
    mkdir -p "$_SDK_"
    mv cmdline-tools tools || true
    mv -v tools "$_SDK_"/
    type -a sdkmanager
    yes | sdkmanager --licenses > /dev/null 2>&1

    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    sdkmanager --update
    ANDROID_VERSION=26
    ANDROID_BUILD_TOOLS_VERSION=26.0.2
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
        "platforms;android-${ANDROID_VERSION}" \
        "platform-tools"
    ANDROID_VERSION=25
    redirect_cmd sdkmanager "platforms;android-${ANDROID_VERSION}"
    ANDROID_BUILD_TOOLS_VERSION=25.0.0
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}"

    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout;1.0.2"
    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout-solver;1.0.2"
    echo y | sdkmanager "build-tools;27.0.3"
    echo y | sdkmanager "platforms;android-27"
    # -- why is this not just called "cmake" ? --
    # cmake_pkg_name=$(sdkmanager --list --verbose|grep -i cmake| tail -n 1 | cut -d \| -f 1 |tr -d " ");
    echo y | sdkmanager "cmake;$_ANDOIRD_CMAKE_VER_"
    # -- why is this not just called "cmake" ? --
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries



    cd $WRKSPACEDIR
    # --- verfiy NDK package ---
    echo "$_ANDROID_NDK_HASH_"'  ndk.zip' \
        > ndk.zip.sha256
    sha256sum ndk.zip
    sha256sum -c ndk.zip.sha256 || exit 1
    # --- verfiy NDK package ---
    redirect_cmd unzip ndk.zip
    set -x
    rm -Rf "$_NDK_"
    mv -v "$_ANDROID_NDK_UNPACKDIR_" "$_NDK_"
    set +x


    echo 'export ARTEFACT_DIR="$AND_ARTEFACT_DIR";export PATH="$AND_PATH";export PKG_CONFIG_PATH="$AND_PKG_CONFIG_PATH";export READELF="$AND_READELF";export GCC="$AND_GCC";export CC="$AND_CC";export CXX="$AND_CXX";export CPPFLAGS="";export LDFLAGS="";export TOOLCHAIN_ARCH="$AND_TOOLCHAIN_ARCH";export TOOLCHAIN_ARCH2="$AND_TOOLCHAIN_ARCH2"' > $_HOME_/pp
    chmod u+x $_HOME_/pp
    rm -Rf "$_s_"
    mkdir -p "$_s_"

    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    . $_HOME_/pp
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##

    echo "CC=""$CC"
    echo "GCC=""$GCC"
    echo "PATH=""$PATH"

    mkdir -p "$PKG_CONFIG_PATH"
    redirect_cmd $_NDK_/build/tools/make_standalone_toolchain.py --arch "$TOOLCHAIN_ARCH" \
        --install-dir "$_toolchain_"/arm-linux-androideabi --api 21 --force


    if [ "$build_yasm""x" == "1x" ]; then
    # --- YASM ---
    cd $_s_
    rm -Rf yasm
    git clone --depth=1 --branch=v1.3.0 https://github.com/yasm/yasm.git || exit 1
    khq_verify_git_commit "$_s_/yasm" "$_YASM_COMMIT_"
    cd $_s_/yasm/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";$_s_/yasm/configure --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
        --disable-shared --disable-soname-versions --host=arm-linux-androideabi \
        --with-sysroot="$_toolchain_"/arm-linux-androideabi/sysroot
    cd "$_BLD_"
    make -j $_CPUS_
    ret_=$?
    if [ $ret_ -ne 0 ]; then
        sleep 10
        make clean
        make -j $_CPUS_ || exit 1
    fi
    cd "$_BLD_";make install
    # --- YASM ---
    fi



    # --- LIBAV ---
    cd $_s_;git clone https://github.com/FFmpeg/FFmpeg libav
    cd $_s_/libav/; git checkout "$_FFMPEG_VERSION_" || exit 1
    khq_verify_git_commit "$_s_/libav" "$_FFMPEG_COMMIT_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";

    ECFLAGS="-Os -fpic -march=armv7-a -mfloat-abi=softfp -mfpu=neon -marm -mthumb -D__thumb__"
    ELDFLAGS=""
    ARCH_SPECIFIC="--arch=arm --cpu=armv7-a --cross-prefix=arm-linux-androideabi- --enable-cross-compile"

    $_s_/libav/configure \
        --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
        ${ARCH_SPECIFIC} \
        --target-os=android \
        --sysroot="$_toolchain_"/arm-linux-androideabi/sysroot \
        --extra-cflags="$ECFLAGS" \
        --extra-ldflags="$ELDFLAGS" \
        --disable-shared --enable-static \
        --enable-pthreads \
        --disable-symver \
        --disable-devices --disable-programs \
        --disable-doc --disable-avdevice \
        --disable-swscale \
        --disable-network --disable-everything \
        --disable-bzlib \
        --disable-libxcb-shm \
        --disable-libxcb-xfixes \
        --enable-ffmpeg --enable-ffprobe \
        --enable-parser=h264 \
        --enable-runtime-cpudetect \
        --enable-jni \
        --enable-neon \
        --disable-mediacodec \
        --disable-decoder=h264_mediacodec \
        --enable-gpl --enable-decoder=h264 || exit 1

    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBAV ---



    # --- X264 ---
    # export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    cd $_s_;git clone https://code.videolan.org/videolan/x264.git
    # KHANDAQ (audit): _X264_VERSION_ is already a full sha1, but the checkout must not fail silently --
    # without this the build would just continue on whatever the default branch happens to be.
    cd $_s_/x264/; git checkout "$_X264_VERSION_" || exit 1 # 0a84d986e7020f8344f00752e3600b9769cc1e85 # stable
    khq_verify_git_commit "$_s_/x264" "$_X264_VERSION_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";
    $_s_/x264/configure --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
        --disable-opencl --enable-static \
        --disable-avs --disable-cli --enable-pic \
        --host=arm-linux-androideabi \
        --sysroot="$_toolchain_"/arm-linux-androideabi/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- X264 ---



    # --- LIBVPX ---
    cd $_s_;git clone --depth=1 --branch="$_VPX_VERSION_" https://github.com/webmproject/libvpx.git || exit 1
    khq_verify_git_commit "$_s_/libvpx" "$_VPX_COMMIT_"
    # KHANDAQ (audit #8): backport CVE-2024-5197 (integer overflow in vpx_img_alloc/vpx_img_wrap) onto the
    # pinned v1.8.0 as a targeted dimension guard — the upstream 1.14.x fix commits don't apply to 1.8.0's
    # long-diverged vpx_image.c. Reachable from an attacker-controlled decoded frame size. Fail-fast.
    cd $_s_/libvpx && patch -p1 < /root/work/patches/khandaq-libvpx-cve-2024-5197.patch || exit 1; cd $_s_
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
                export CFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
        $_s_/libvpx/configure \
          --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
          --sdk-path="$_NDK_" \
          --disable-examples \
          --disable-unit-tests \
          --target=armv7-android-gcc \
          --size-limit=16384x16384 \
          --enable-onthefly-bitpacking \
          --disable-runtime-cpu-detect \
          --enable-realtime-only \
          --enable-multi-res-encoding \
          --enable-temporal-denoising || exit 1

    cd "$_BLD_";make V=1 -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBVPX ---




    # --- OPUS ---
    cd $_s_;git clone --depth=1 --branch="$_OPUS_VERSION_" https://github.com/xiph/opus.git || exit 1
    khq_verify_git_commit "$_s_/opus" "$_OPUS_COMMIT_"
    cd $_s_/opus/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    $_s_/opus/configure --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
        --disable-shared --disable-soname-versions --host=arm-linux-androideabi \
        --enable-float-approx \
        --with-sysroot="$_toolchain_"/arm-linux-androideabi/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- OPUS ---
       


    # --- LIBSODIUM ---
    cd $_s_;rm -Rf libsodium ; git clone --depth=1 --branch="$_LIBSODIUM_VERSION_" https://github.com/jedisct1/libsodium.git || exit 1
    khq_verify_git_commit "$_s_/libsodium" "$_LIBSODIUM_COMMIT_"
    cd $_s_/libsodium/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 ";export CFLAGS=" -g -Os -mfloat-abi=softfp -mfpu=vfpv3-d16 -mthumb -marm -march=armv7-a "
    $_s_/libsodium/configure --disable-asm --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
        --disable-shared --disable-soname-versions --host=arm-linux-androideabi \
        --with-sysroot="$_toolchain_"/arm-linux-androideabi/sysroot --disable-pie
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    export CFLAGS=" -g -O3 "
    # --- LIBSODIUM ---



fi


cd $_s_;rm -Rf c-toxcore

cd $_s_;git clone https://github.com/zoff99/c-toxcore c-toxcore
# KHANDAQ (audit): no fallback to the mutable branch. zoff99/zoxcore_local_fork has already moved past this
# pin, so a failed checkout used to silently build unreviewed upstream code into the shipped .so.
cd $_s_;cd c-toxcore;git checkout "2e7a0675c5fadc6c362e67cb66cc8925bdff8816" || exit 1
cd "$_s_"/c-toxcore && if [ -f /root/work/patches/apply_khandaq_partb.py ]; then python3 /root/work/patches/apply_khandaq_partb.py toxcore/onion_client.c || exit 1; else echo "KHANDAQ(#201 CI): apply_khandaq_partb.py absent -- skipping onion_client patch"; fi ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_patch.py toxcore/Messenger.c || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_media_resend.py toxcore/group_connection.c || exit 1 ; cd "$_s_"
# KHANDAQ (audit F2): bound the chroma copies in toxav_ngc_video_decode — a group peer sending a 4:4:4 SPS
# makes ffmpeg emit chroma planes as wide as luma and overflows the caller's u/v buffers. Fail-fast.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_ngc_chroma.py toxav/toxav.c || exit 1 ; cd "$_s_"
# KHANDAQ (2026-08-23): guard the audio payload length. Android clones c-toxcore fresh, so the fix
# made in the vendored iOS/desktop copies would otherwise never reach the shipped .so — same reason
# the libvpx CVE backport is applied here rather than committed. Fail-fast: a silent skip means an
# .so built without the fix while the build reports success.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_audio_length.py toxav/audio.c || exit 1 ; cd "$_s_"
# KHANDAQ (C1, audio loss concealment): a lost audio packet is decoded from the in-band FEC copy the next one
# carries, and that packet is played instead of dropped. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_audio_conceal.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C2, VP8 rate control): the VP8 encoder is given its time in its own units (0.1 ms), so its rate
# control meets the bitrate; Android keeps cpu-used 16. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_vp8_rate.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C3, video keyframe recovery): a damaged H264 frame is not decoded until a whole IDR (1.5 s at most),
# and the sender is asked for a keyframe. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_keyframe_wait.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (join by ID): a friend's invite can finish a join by group ID — Messenger.c stops dropping it,
# and gc_accept_invite() replaces the chat no peer has answered. The iOS copy of toxcore carries the
# same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_join_by_id.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (group search key): look a group up on the DHT by its chat id, not by a random key, so a
# join by chat id finds the members that are online (the Khandaq Community founder). The desktop and
# iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_group_search_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (FTV2 stale accept): toxcore's stale-receiver step (SEEK + ACCEPT) runs only for an FTV2
# transfer this side accepted and has not paused, so an offer waiting for the person no longer starts
# the sender and a paused transfer stays paused. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_ftv2_stale_accept.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc IPv6 MTU): every group packet we send is at most 1232 bytes of UDP payload, so it fits
# the IPv6 minimum MTU and a direct IPv6 path does not split it into IP fragments that get lost;
# chunks of up to 1372 bytes from a peer before this change are still accepted. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_ipv6_mtu.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.59, group files): a group member behind a gap catches up with a file. A fragment that
# comes out of order is kept and acknowledged, what is kept is taken in one go and acknowledged by its
# own id, and a kept copy of what then comes in order goes. The sending side is apply_khandaq_media_resend.py
# (#201) above. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_recv_gap.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc held broadcasts, inbox #75 and #78): a private message sent to a group member around a new handshake is
# not lost, and late copies of handshake datagrams no longer hold up a member that joins. A broadcast from a peer not
# yet confirmed is kept until it is, the messages a new handshake left unacknowledged go again after our peer info, a
# late copy of a handshake request no longer resets the connection, a late copy of the response no longer sets the
# receive id back, and a packet held in the send array counts as sent. KHANDAQ (gc held broadcasts, custom packets):
# the custom packets a new handshake left unacknowledged go again too, of the types whose receivers take a copy as
# they took the first. KHANDAQ (gc held broadcasts, private message length): a private message of 1372 bytes is taken.
# KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that does not fit leaves the next message id whole.
# Runs right after the receive gap patch, whose text it leaves as it is. The desktop and iOS copies of toxcore carry
# the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_held_broadcasts.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.60, group roaming): a group member whose address changes (Wi-Fi to mobile data) gets what
# we send it at its new address within seconds. It was sent everything at the old address until it
# timed us out a minute later, as its packets from the new one kept the connection direct. Nothing
# changes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_roaming.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_tcp_relays.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (wave 2, C2): toxcore counts the stalls of each TCP relay across its own reconnects, and the app
# can drop a relay that stalled twice within 600 s and carries no friend, so that relays that freeze do
# not keep the 3 onion slots for good. Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc deferred invite): a member restored from its save (a founder that restarted, say) stayed
# connecting with a member that had just joined, which dropped its invite request. The newcomer now keeps the
# request until the peer pings it or 15 s pass, and the restored member sends it again after its state. Nothing
# new goes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay never connected: after a
# handshake request sent out of band the requester numbered its acknowledgement 1, which the peer dropped as a copy of
# the request. What goes after such a request is numbered from 2 now, and an old requester's acknowledgement numbered 1
# is taken; and a saved peer that came back without an address keeps the one we had. Nothing new goes on the wire. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_oob_handshake.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, prompt ack): net_crypto acknowledges a lossless packet that comes at a slow pace in the pass that
# takes it, not with the request of every second: a text no longer waits up to 1 s for its acknowledgement, and its
# sender for the receipt. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_ack.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, quiet connection): a friend at rest is sent a request packet every 3 s, not every second, while
# nothing is missing either way, no call goes and no loss was seen within 60 s. Nothing changes on the wire. It runs
# after the prompt ack, whose acknowledgement it counts. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_quiet.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key keeps that address,
# as TokTok c-toxcore b66b8ded (PR #2938) has it. It lost it, and a node of the LAN that started again on the same
# port was pinged every 2 s for as long as it sent requests. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_key_switch.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT save): the DHT saves at most 2080 nodes and each of them once, as TokTok c-toxcore does since
# 03accfd9ca and 2f1b711a9c: a start that reaches only the LAN no longer saves its loaded nodes again. The nodes are
# packed one at a time, so that dht_save writes what dht_size counted. The format of the save does not change. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT close list): whether the close list holds a node a send nodes names is looked up in the whole close
# list, as ping_add does, not in the bucket of the node's key alone. A node back on its address with a new key keeps
# its entry in the bucket of the key before, so the close list asked it again after each send nodes that named it,
# once a second at most, for as long as it ran with that key. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_close_list.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (task 48, bounded reads): five calls of tox.h that count a list, or size the save, and write it under one
# lock, and only into room for all of it, for the reads of the JNI library on threads other than the tox thread
# (jni-c-toxcore/tox_reads.h, docs/NETWORK.md rule 63). Only the Android JNI library calls them. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc sig key): a group takes a handshake only when the encryption key of its sender is the one its
# signature key gives, as TokTok c-toxcore does since 76b9029950. Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (onion self): a node does not announce itself to its own DHT node, which a response may list
# among the nodes closest to its key, and takes it as a path node only while it holds none, so it is no hop
# of its own paths. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (alive count): toxcore counts the alive packets of each friend, the PACKET_ID_ALIVE that the
# toxcore of every client sends each friend it is linked with every 8 s, over all of the friend's
# links, and the JNI library reads the count of a friend (docs/NETWORK.md rule 69). Nothing changes on
# the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_alive_count.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (quiet links): after a pause of its loop, the JNI library has toxcore drop, before the first
# tox_iterate, each link that is up and that no alive packet of ours went to for 32 s, as the friend has
# dropped it by then (docs/NETWORK.md rule 70). Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc join sync): a member of a group back from its save while a peer still holds it connects at
# once: while it connects, a ping asks for everything, and the first sync request of a new session is
# answered as a first sync (docs/NETWORK.md rule 71). Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed
# there, once and in order: at its timeout the place of its entry keeps what it had not acknowledged,
# the texts and their packets we send the group while it is away are added there, and all of it goes
# right after our peer info when it comes back; a ban drops it (docs/NETWORK.md rule 73). A public
# group keeps nothing, and the packets are as they were. Runs right after the gc join sync patch, on
# the text the patches above made. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_away_texts.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && if [ -n "$KHQ201_INSTRUMENT" ]; then python3 /root/work/patches/apply_khandaq_201_instrument.py toxcore/group_connection.c || exit 1; fi ; cd "$_s_"

# ------ set c-toxcore git commit hash ------
git_hash_for_toxcore=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_toxcore"":YY"
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
cd $_s_/c-toxcore/toxcore/ ; sed -i -e 's;^.*TOX_GIT_COMMIT_HASH.*$;#define TOX_GIT_COMMIT_HASH "'$git_hash_for_toxcore'";' tox.h
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
# ------ set c-toxcore git commit hash ------

cd $_s_/c-toxcore/;autoreconf -fi
rm -Rf "$_BLD_"
mkdir -p "$_BLD_"
cd "$_BLD_";$_s_/c-toxcore/configure \
    CFLAGS=" -DNDEBUG $DEBUG_TOXCORE_LOGGING -DTOX_CAPABILITIES_ACTIVE -D HW_CODEC_CONFIG_TRIFA -O3 -g -Wall -Wextra -funwind-tables -Wl,--no-merge-exidx-entries -Wno-deprecated-declarations -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function --param=ssp-buffer-size=1 -fstack-protector-all" \
    --prefix="$_toolchain_"/arm-linux-androideabi/sysroot/usr \
    --disable-soname-versions --host=arm-linux-androideabi \
    --with-sysroot="$_toolchain_"/arm-linux-androideabi/sysroot \
    --disable-testing --disable-rt


cd "$_BLD_";export V=1 VERBOSE=1;make -j $_CPUS_ || exit 1
cd "$_BLD_";make install
# KHANDAQ (NET-09): the JNI library gives toxcore a clock that counts the sleep through Tox_System
# (docs/NETWORK.md rule 65), which toxcore declares in a header its make install leaves out.
cp -av "$_s_"/c-toxcore/toxcore/tox_private.h "$_toolchain_"/arm-linux-androideabi/sysroot/usr/include/tox/ || exit 1



# ----- get the source -----
rm -Rf $_s_/jni-c-toxcore
rm -Rf $_s_/trifa_src
mkdir -p $_s_/jni-c-toxcore
mkdir -p $_s_/trifa_src
cp -av /root/work/jni-c-toxcore $_s_/
# ----- get the source -----






# --- filter_audio ---
#cd $_s_/jni-c-toxcore/filter_audio; make clean; make
#cd $_s_/jni-c-toxcore/filter_audio; ls -hal
#cp -av $_s_/jni-c-toxcore/filter_audio/libfilteraudio.a "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/
#cp -av $_s_/jni-c-toxcore/filter_audio/filter_audio.h "$_toolchain_"/arm-linux-androideabi/sysroot/usr/include/
# --- filter_audio ---







echo ""
echo ""
echo "compiling jni-c-toxcore ..."


## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------


# make certain warnings into errors!
# WARNS=' -Werror=div-by-zero -Werror=sign-compare -Werror=format=2 -Werror=implicit-function-declaration '

WARNS=''
add_flag()     { WARNS="$WARNS $@";               }

# Add all warning flags we can.
add_flag -Wall
add_flag -Wextra
add_flag -Weverything

# Disable specific warning flags for both C and C++.

# TODO(iphydf): Clean these up. Probably all of these are actual bugs.
add_flag -Wno-cast-align
# Very verbose, not very useful. This warns about things like int -> uint
# conversions that change sign without a cast and narrowing conversions.
add_flag -Wno-conversion
# TODO(iphydf): Check enum values when received from the user, then assume
# correctness and remove this suppression.
add_flag -Wno-covered-switch-default
# Due to clang's tolower() macro being recursive
# https://github.com/TokTok/c-toxcore/pull/481
add_flag -Wno-disabled-macro-expansion
# We don't put __attribute__ on the public API.
add_flag -Wno-documentation-deprecated-sync
# Bootstrap daemon does this.
add_flag -Wno-format-nonliteral
# struct Foo foo = {0}; is a common idiom.
add_flag -Wno-missing-field-initializers
# Useful sometimes, but we accept padding in structs for clarity.
# Reordering fields to avoid padding will reduce readability.
add_flag -Wno-padded
# This warns on things like _XOPEN_SOURCE, which we currently need (we
# probably won't need these in the future).
add_flag -Wno-reserved-id-macro
# TODO(iphydf): Clean these up. They are likely not bugs, but still
# potential issues and probably confusing.
add_flag -Wno-sign-compare
# Our use of mutexes results in a false positive, see 1bbe446.
add_flag -Wno-thread-safety-analysis
# File transfer code has this.
add_flag -Wno-type-limits
# Callbacks often don't use all their parameters.
add_flag -Wno-unused-parameter
# libvpx uses __attribute__((unused)) for "potentially unused" static
# functions to avoid unused static function warnings.
add_flag -Wno-used-but-marked-unused
# We use variable length arrays a lot.
add_flag -Wno-vla

# Disable specific warning flags for C++.

# Comma at end of enum is supported everywhere we run.
#add_cxx_flag -Wno-c++98-compat-pedantic
# TODO(iphydf): Stop using flexible array members.
#add_cxx_flag -Wno-c99-extensions
# We're C-compatible, so use C style casts.
#add_cxx_flag -Wno-old-style-cast

# Downgrade to warning so we still see it.
# add_flag -Wno-error=documentation-unknown-command
add_flag -Wno-documentation-unknown-command

add_flag -Wno-error=unreachable-code
add_flag -Wno-error=unused-variable


# added by Zoff
# add_flag -Wno-error=double-promotion
add_flag -Wno-double-promotion

# add_flag -Wno-error=missing-variable-declarations
add_flag -Wno-missing-variable-declarations

# add_flag -Wno-error=missing-prototypes
add_flag -Wno-missing-prototypes

add_flag -Wno-error=incompatible-pointer-types-discards-qualifiers
add_flag -Wno-error=deprecated-declarations

# add_flag -Wno-error=unused-macros
add_flag -Wno-unused-macros

#add_flag -Wno-error=bad-function-cast
add_flag -Wno-bad-function-cast

#add_flag -Wno-error=float-equal
add_flag -Wno-float-equal

#add_flag -Wno-error=cast-qual
add_flag -Wno-cast-qual

#add_flag -Wno-error=strict-prototypes
add_flag -Wno-strict-prototypes

#add_flag -Wno-error=gnu-statement-expression
add_flag -Wno-gnu-statement-expression

#add_flag -Wno-error=documentation
add_flag -Wno-documentation

# reactivate this later! ------------
# add_flag -Wno-error=pointer-sign
add_flag -Wno-pointer-sign
# reactivate this later! ------------


add_flag -Werror
add_flag -fdiagnostics-color=always


echo '#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wlanguage-extension-token"
#pragma GCC diagnostic ignored "-Wpedantic"
' > "$_NDK_"/sources/android/cpufeatures/cpu-features2.c
cat "$_NDK_"/sources/android/cpufeatures/cpu-features.c >> "$_NDK_"/sources/android/cpufeatures/cpu-features2.c
echo '#pragma GCC diagnostic pop
' >> "$_NDK_"/sources/android/cpufeatures/cpu-features2.c

## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------










#    -Wall -Wextra
#    -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function \
#    -Wno-pointer-sign -Wno-unused-but-set-variable \

echo ""
echo ""
echo "-------- compiler version --------"
echo "-------- compiler version --------"
$GCC --version
echo "-------- compiler version --------"
echo "-------- compiler version --------"
echo ""
echo ""

git_hash_for_jni=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_jni"":YY"

cd $_s_/jni-c-toxcore/; export V=1;$GCC -O3 -g -shared \
    $WARNS \
    -DGIT_HASH=\"$git_hash_for_jni\" \
    -funwind-tables -Wl,--no-merge-exidx-entries -Wl,-soname,libjni-c-toxcore.so \
    jni-c-toxcore.c -o libjni-c-toxcore.so \
    -std=gnu99 -I"$_toolchain_"/arm-linux-androideabi/sysroot/usr/include \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libtoxcore.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libtoxencryptsave.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libtoxav.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libvpx.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libopus.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libsodium.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libx264.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libavcodec.a \
    "$_toolchain_"/arm-linux-androideabi/sysroot/usr/lib/libavutil.a \
    coffeecatch.c coffeejni.c \
    -lm -llog "$_NDK_"/sources/android/cpufeatures/cpu-features2.c || exit 1

res=$?

echo "... done"


if [ $res -ne 0 ]; then
    echo "ERROR"
    exit 1
fi

echo ""
echo ""
ls -hal $_s_/jni-c-toxcore/libjni-c-toxcore.so


mkdir -p $CIRCLE_ARTIFACTS/android/libs/armeabi/
cp -av $_s_/jni-c-toxcore/libjni-c-toxcore.so $CIRCLE_ARTIFACTS/android/libs/armeabi/

$READELF -d $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -a $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -A $_s_/jni-c-toxcore/libjni-c-toxcore.so

file $_s_/jni-c-toxcore/libjni-c-toxcore.so

# --> /root/work//artefacts//android/libs/armeabi/libjni-c-toxcore.so

#### ARM build ###############################################











#### ARM64 build ###############################################


echo $_HOME_

export _SRC_=$_HOME_/arm64_build/
export _INST_=$_HOME_/arm64_inst/

echo $_SRC_
echo $_INST_

rm -Rf $_SRC_
rm -Rf $_INST_

mkdir -p $_SRC_
mkdir -p $_INST_




export _SDK_="$_INST_/sdk"
export _NDK_="$_INST_/ndk/"
export _BLD_="$_SRC_/build/"
export _CPUS_=$numcpus_

export _toolchain_="$_INST_/toolchains/"
export _s_="$_SRC_/"
export CF2=" -ftree-vectorize "
export CF3=" -funsafe-math-optimizations -ffast-math "
# ---- arm -----
export AND_TOOLCHAIN_ARCH="arm64"
export AND_TOOLCHAIN_ARCH2="aarch64"
export AND_TOOLCHAIN_ARCH3="aarch64-linux-android"
export AND_PATH="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin:$ORIG_PATH_"
export AND_PKG_CONFIG_PATH="$_toolchain_/$AND_TOOLCHAIN_ARCH/sysroot/usr/lib/pkgconfig"
export AND_CC="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/aarch64-linux-android-clang"
export AND_AS="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/aarch64-linux-android-as"
export AND_GCC="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/aarch64-linux-android-clang"
export AND_CXX="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/aarch64-linux-android-clang++"
export AND_READELF="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/aarch64-linux-android-readelf"
export AND_ARTEFACT_DIR="arm64"

export PATH="$_SDK_"/tools/bin:$ORIG_PATH_

export ANDROID_NDK_HOME="$_NDK_"
export ANDROID_HOME="$_SDK_"

alias sdkmanager="$_SDK_"/tools/bin/sdkmanager --sdk_root="$_SDK_"/tools

mkdir -p $_toolchain_
mkdir -p $AND_PKG_CONFIG_PATH
mkdir -p $WRKSPACEDIR


if [ "$full""x" == "1x" ]; then

    if [ "$download_full""x" == "1x" ]; then
        cd $WRKSPACEDIR
        redirect_cmd curl https://dl.google.com/android/repository/commandlinetools-linux-${_ANDROID_SDK_TOOLS}_latest.zip -o sdk.zip

        cd $WRKSPACEDIR
        # KHANDAQ (audit): https, not plaintext http (the ARM section already did; these three did not).
        redirect_cmd curl https://dl.google.com/android/repository/"$_ANDROID_NDK_FILE_" -o ndk.zip
    fi

    cd $WRKSPACEDIR
    # --- verfiy SDK package ---
    echo "$_ANDROID_DSK_HASH_"'  sdk.zip' \
        > sdk.zip.sha256
    sha256sum -c sdk.zip.sha256 || exit 1
    # --- verfiy SDK package ---
    redirect_cmd unzip sdk.zip
    mkdir -p "$_SDK_"
    mv cmdline-tools tools || true
    mv -v tools "$_SDK_"/
    yes | sdkmanager --licenses > /dev/null 2>&1

    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    sdkmanager --update
    ANDROID_VERSION=26
    ANDROID_BUILD_TOOLS_VERSION=26.0.2
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
        "platforms;android-${ANDROID_VERSION}" \
        "platform-tools"
    ANDROID_VERSION=25
    redirect_cmd sdkmanager "platforms;android-${ANDROID_VERSION}"
    ANDROID_BUILD_TOOLS_VERSION=25.0.0
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}"

    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout;1.0.2"
    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout-solver;1.0.2"
    echo y | sdkmanager "build-tools;27.0.3"
    echo y | sdkmanager "platforms;android-27"
    # -- why is this not just called "cmake" ? --
    # cmake_pkg_name=$($ANDROID_HOME/tools/bin/sdkmanager --list --verbose|grep -i cmake| tail -n 1 | cut -d \| -f 1 |tr -d " ");
    echo y | sdkmanager "cmake;$_ANDOIRD_CMAKE_VER_"
    # -- why is this not just called "cmake" ? --
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries



    cd $WRKSPACEDIR
    # --- verfiy NDK package ---
    echo "$_ANDROID_NDK_HASH_"'  ndk.zip' \
        > ndk.zip.sha256
    sha256sum -c ndk.zip.sha256 || exit 1
    # --- verfiy NDK package ---
    redirect_cmd unzip ndk.zip
    rm -Rf "$_NDK_"
    mv -v "$_ANDROID_NDK_UNPACKDIR_" "$_NDK_"



    echo 'export ARTEFACT_DIR="$AND_ARTEFACT_DIR";export PATH="$AND_PATH";export PKG_CONFIG_PATH="$AND_PKG_CONFIG_PATH";export READELF="$AND_READELF";export GCC="$AND_GCC";export CC="$AND_CC";export CXX="$AND_CXX";export CPPFLAGS="";export LDFLAGS="";export TOOLCHAIN_ARCH="$AND_TOOLCHAIN_ARCH";export TOOLCHAIN_ARCH2="$AND_TOOLCHAIN_ARCH2"' > $_HOME_/pp
    chmod u+x $_HOME_/pp
    rm -Rf "$_s_"
    mkdir -p "$_s_"


    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    . $_HOME_/pp
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##


    mkdir -p "$PKG_CONFIG_PATH"
    redirect_cmd $_NDK_/build/tools/make_standalone_toolchain.py --arch "$TOOLCHAIN_ARCH" \
        --install-dir "$_toolchain_"/arm64 --api 21 --force


    if [ "$build_yasm""x" == "1x" ]; then
    # --- YASM ---
    cd $_s_
    rm -Rf yasm
    git clone --depth=1 --branch=v1.3.0 https://github.com/yasm/yasm.git || exit 1
    khq_verify_git_commit "$_s_/yasm" "$_YASM_COMMIT_"
    cd $_s_/yasm/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";$_s_/yasm/configure --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-shared --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
        --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot || exit 1
    cd "$_BLD_"
    make -j $_CPUS_
    ret_=$?
    if [ $ret -ne 0 ]; then
        sleep 10
        make clean
        make -j $_CPUS_ || exit 1
    fi
    cd "$_BLD_";make install
    # --- YASM ---
    fi



    # --- LIBAV ---
    cd $_s_;git clone https://github.com/FFmpeg/FFmpeg libav
    cd $_s_/libav/; git checkout "$_FFMPEG_VERSION_" || exit 1
    khq_verify_git_commit "$_s_/libav" "$_FFMPEG_COMMIT_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";

    ECFLAGS="-Os -fpic"
    ELDFLAGS=""
    ARCH_SPECIFIC="--arch=arm64 --cross-prefix=$AND_TOOLCHAIN_ARCH3- --enable-cross-compile"

    $_s_/libav/configure \
        --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        ${ARCH_SPECIFIC} \
        --target-os=android \
        --sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot \
        --extra-cflags="$ECFLAGS" \
        --extra-ldflags="$ELDFLAGS" \
        --disable-shared --enable-static \
        --enable-pthreads \
        --disable-symver \
        --disable-devices --disable-programs \
        --disable-doc --disable-avdevice \
        --disable-swscale \
        --disable-network --disable-everything \
        --disable-bzlib \
        --disable-libxcb-shm \
        --disable-libxcb-xfixes \
        --enable-ffmpeg --enable-ffprobe \
        --enable-parser=h264 \
        --enable-runtime-cpudetect \
        --enable-jni \
        --enable-neon \
        --disable-mediacodec \
        --disable-decoder=h264_mediacodec \
        --enable-gpl --enable-decoder=h264 || exit 1
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBAV ---



    # --- X264 ---
    # export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    cd $_s_;git clone https://code.videolan.org/videolan/x264.git
    # KHANDAQ (audit): _X264_VERSION_ is already a full sha1, but the checkout must not fail silently --
    # without this the build would just continue on whatever the default branch happens to be.
    cd $_s_/x264/; git checkout "$_X264_VERSION_" || exit 1 # 0a84d986e7020f8344f00752e3600b9769cc1e85 # stable
    khq_verify_git_commit "$_s_/x264" "$_X264_VERSION_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";
    $_s_/x264/configure --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-opencl --enable-static \
        --disable-avs --disable-cli --enable-pic \
        --host="$AND_TOOLCHAIN_ARCH3" \
        --sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- X264 ---


# find "$_toolchain_"/"$AND_TOOLCHAIN_ARCH" -name 'arm_neon.h'
# ls -al /root/work//arm64_inst//toolchains//arm64/lib64/clang/3.8.256229/include/arm_neon.h
# ls -al /root/work//arm64_inst//toolchains//arm64/lib64/clang/3.8/include/arm_neon.h
# ls -al /root/work//arm64_inst//toolchains//arm64/lib/gcc/aarch64-linux-android/4.9.x/include/arm_neon.h

    # --- LIBVPX ---
    cd $_s_;git clone --depth=1 --branch="$_VPX_VERSION_" https://github.com/webmproject/libvpx.git || exit 1
    khq_verify_git_commit "$_s_/libvpx" "$_VPX_COMMIT_"
    # KHANDAQ (audit #8): backport CVE-2024-5197 (integer overflow in vpx_img_alloc/vpx_img_wrap) onto the
    # pinned v1.8.0 as a targeted dimension guard — the upstream 1.14.x fix commits don't apply to 1.8.0's
    # long-diverged vpx_image.c. Reachable from an attacker-controlled decoded frame size. Fail-fast.
    cd $_s_/libvpx && patch -p1 < /root/work/patches/khandaq-libvpx-cve-2024-5197.patch || exit 1; cd $_s_
    cd $_s_;wget 'https://raw.githubusercontent.com/cmeng-git/vpx-android/de613e367ea86190955a836c3c0f2bc0f260562f/patches/10.libvpx_configure.sh.patch' -O aa.patch || exit 1
    # KHANDAQ (audit): the URL is commit-pinned, but nothing checked the bytes -- this patch rewrites
    # libvpx's configure.sh, i.e. it is build-executable content. Gate it on sha256.
    cd $_s_; echo "$_VPX_ANDROID_PATCH_HASH_"'  aa.patch' \
        > aa.patch.sha256
    cd $_s_; sha256sum -c aa.patch.sha256 || exit 1
    # KHANDAQ (audit #8): fail-fast on a bad patch apply (was silently ignored -> misconfigured arm64 .so).
    # Harmless at the pinned v1.8.0 (patch matches); if/when the libvpx CVE bump lands, this catches a
    # patch mismatch loudly instead of shipping a broken toolchain. See the _VPX_VERSION_ TODO above.
    cd $_s_; patch -p1 < aa.patch || exit 1
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
                export CFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
        $_s_/libvpx/configure \
          --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
          --sdk-path="$_NDK_" \
          --disable-examples \
          --disable-unit-tests \
          --target=arm64-android-gcc \
          --size-limit=16384x16384 \
          --enable-onthefly-bitpacking \
          --disable-runtime-cpu-detect \
          --enable-realtime-only \
          --enable-multi-res-encoding \
          --enable-temporal-denoising || exit 1

    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    unset CFLAGS
    unset CXXFLAGS
    # --- LIBVPX ---




    # --- OPUS ---
    cd $_s_;git clone --depth=1 --branch="$_OPUS_VERSION_" https://github.com/xiph/opus.git || exit 1
    khq_verify_git_commit "$_s_/opus" "$_OPUS_COMMIT_"
    cd $_s_/opus/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    $_s_/opus/configure --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-shared --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
        --enable-float-approx \
        --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- OPUS ---
       


    # --- LIBSODIUM ---
    cd $_s_;rm -Rf libsodium ; git clone --depth=1 --branch="$_LIBSODIUM_VERSION_" https://github.com/jedisct1/libsodium.git || exit 1
    khq_verify_git_commit "$_s_/libsodium" "$_LIBSODIUM_COMMIT_"
    cd $_s_/libsodium/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -Os -march=armv8-a ";export CFLAGS=" -g -Os -march=armv8-a "
    $_s_/libsodium/configure --disable-asm --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-shared --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
        --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot --disable-pie
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    export CFLAGS=" -g -O3 "
    export CXXFLAGS=" -g -O3 "
    # --- LIBSODIUM ---



fi


cd $_s_;rm -Rf c-toxcore

cd $_s_;git clone https://github.com/zoff99/c-toxcore c-toxcore
# KHANDAQ (audit): no fallback to the mutable branch. zoff99/zoxcore_local_fork has already moved past this
# pin, so a failed checkout used to silently build unreviewed upstream code into the shipped .so.
cd $_s_;cd c-toxcore;git checkout "2e7a0675c5fadc6c362e67cb66cc8925bdff8816" || exit 1
cd "$_s_"/c-toxcore && if [ -f /root/work/patches/apply_khandaq_partb.py ]; then python3 /root/work/patches/apply_khandaq_partb.py toxcore/onion_client.c || exit 1; else echo "KHANDAQ(#201 CI): apply_khandaq_partb.py absent -- skipping onion_client patch"; fi ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_patch.py toxcore/Messenger.c || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_media_resend.py toxcore/group_connection.c || exit 1 ; cd "$_s_"
# KHANDAQ (audit F2): bound the chroma copies in toxav_ngc_video_decode — a group peer sending a 4:4:4 SPS
# makes ffmpeg emit chroma planes as wide as luma and overflows the caller's u/v buffers. Fail-fast.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_ngc_chroma.py toxav/toxav.c || exit 1 ; cd "$_s_"
# KHANDAQ (2026-08-23): guard the audio payload length. Android clones c-toxcore fresh, so the fix
# made in the vendored iOS/desktop copies would otherwise never reach the shipped .so — same reason
# the libvpx CVE backport is applied here rather than committed. Fail-fast: a silent skip means an
# .so built without the fix while the build reports success.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_audio_length.py toxav/audio.c || exit 1 ; cd "$_s_"
# KHANDAQ (C1, audio loss concealment): a lost audio packet is decoded from the in-band FEC copy the next one
# carries, and that packet is played instead of dropped. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_audio_conceal.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C2, VP8 rate control): the VP8 encoder is given its time in its own units (0.1 ms), so its rate
# control meets the bitrate; Android keeps cpu-used 16. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_vp8_rate.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C3, video keyframe recovery): a damaged H264 frame is not decoded until a whole IDR (1.5 s at most),
# and the sender is asked for a keyframe. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_keyframe_wait.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (join by ID): a friend's invite can finish a join by group ID — Messenger.c stops dropping it,
# and gc_accept_invite() replaces the chat no peer has answered. The iOS copy of toxcore carries the
# same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_join_by_id.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (group search key): look a group up on the DHT by its chat id, not by a random key, so a
# join by chat id finds the members that are online (the Khandaq Community founder). The desktop and
# iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_group_search_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (FTV2 stale accept): toxcore's stale-receiver step (SEEK + ACCEPT) runs only for an FTV2
# transfer this side accepted and has not paused, so an offer waiting for the person no longer starts
# the sender and a paused transfer stays paused. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_ftv2_stale_accept.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc IPv6 MTU): every group packet we send is at most 1232 bytes of UDP payload, so it fits
# the IPv6 minimum MTU and a direct IPv6 path does not split it into IP fragments that get lost;
# chunks of up to 1372 bytes from a peer before this change are still accepted. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_ipv6_mtu.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.59, group files): a group member behind a gap catches up with a file. A fragment that
# comes out of order is kept and acknowledged, what is kept is taken in one go and acknowledged by its
# own id, and a kept copy of what then comes in order goes. The sending side is apply_khandaq_media_resend.py
# (#201) above. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_recv_gap.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc held broadcasts, inbox #75 and #78): a private message sent to a group member around a new handshake is
# not lost, and late copies of handshake datagrams no longer hold up a member that joins. A broadcast from a peer not
# yet confirmed is kept until it is, the messages a new handshake left unacknowledged go again after our peer info, a
# late copy of a handshake request no longer resets the connection, a late copy of the response no longer sets the
# receive id back, and a packet held in the send array counts as sent. KHANDAQ (gc held broadcasts, custom packets):
# the custom packets a new handshake left unacknowledged go again too, of the types whose receivers take a copy as
# they took the first. KHANDAQ (gc held broadcasts, private message length): a private message of 1372 bytes is taken.
# KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that does not fit leaves the next message id whole.
# Runs right after the receive gap patch, whose text it leaves as it is. The desktop and iOS copies of toxcore carry
# the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_held_broadcasts.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.60, group roaming): a group member whose address changes (Wi-Fi to mobile data) gets what
# we send it at its new address within seconds. It was sent everything at the old address until it
# timed us out a minute later, as its packets from the new one kept the connection direct. Nothing
# changes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_roaming.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_tcp_relays.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (wave 2, C2): toxcore counts the stalls of each TCP relay across its own reconnects, and the app
# can drop a relay that stalled twice within 600 s and carries no friend, so that relays that freeze do
# not keep the 3 onion slots for good. Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc deferred invite): a member restored from its save (a founder that restarted, say) stayed
# connecting with a member that had just joined, which dropped its invite request. The newcomer now keeps the
# request until the peer pings it or 15 s pass, and the restored member sends it again after its state. Nothing
# new goes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay never connected: after a
# handshake request sent out of band the requester numbered its acknowledgement 1, which the peer dropped as a copy of
# the request. What goes after such a request is numbered from 2 now, and an old requester's acknowledgement numbered 1
# is taken; and a saved peer that came back without an address keeps the one we had. Nothing new goes on the wire. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_oob_handshake.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, prompt ack): net_crypto acknowledges a lossless packet that comes at a slow pace in the pass that
# takes it, not with the request of every second: a text no longer waits up to 1 s for its acknowledgement, and its
# sender for the receipt. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_ack.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, quiet connection): a friend at rest is sent a request packet every 3 s, not every second, while
# nothing is missing either way, no call goes and no loss was seen within 60 s. Nothing changes on the wire. It runs
# after the prompt ack, whose acknowledgement it counts. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_quiet.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key keeps that address,
# as TokTok c-toxcore b66b8ded (PR #2938) has it. It lost it, and a node of the LAN that started again on the same
# port was pinged every 2 s for as long as it sent requests. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_key_switch.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT save): the DHT saves at most 2080 nodes and each of them once, as TokTok c-toxcore does since
# 03accfd9ca and 2f1b711a9c: a start that reaches only the LAN no longer saves its loaded nodes again. The nodes are
# packed one at a time, so that dht_save writes what dht_size counted. The format of the save does not change. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT close list): whether the close list holds a node a send nodes names is looked up in the whole close
# list, as ping_add does, not in the bucket of the node's key alone. A node back on its address with a new key keeps
# its entry in the bucket of the key before, so the close list asked it again after each send nodes that named it,
# once a second at most, for as long as it ran with that key. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_close_list.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (task 48, bounded reads): five calls of tox.h that count a list, or size the save, and write it under one
# lock, and only into room for all of it, for the reads of the JNI library on threads other than the tox thread
# (jni-c-toxcore/tox_reads.h, docs/NETWORK.md rule 63). Only the Android JNI library calls them. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc sig key): a group takes a handshake only when the encryption key of its sender is the one its
# signature key gives, as TokTok c-toxcore does since 76b9029950. Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (onion self): a node does not announce itself to its own DHT node, which a response may list
# among the nodes closest to its key, and takes it as a path node only while it holds none, so it is no hop
# of its own paths. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (alive count): toxcore counts the alive packets of each friend, the PACKET_ID_ALIVE that the
# toxcore of every client sends each friend it is linked with every 8 s, over all of the friend's
# links, and the JNI library reads the count of a friend (docs/NETWORK.md rule 69). Nothing changes on
# the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_alive_count.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (quiet links): after a pause of its loop, the JNI library has toxcore drop, before the first
# tox_iterate, each link that is up and that no alive packet of ours went to for 32 s, as the friend has
# dropped it by then (docs/NETWORK.md rule 70). Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc join sync): a member of a group back from its save while a peer still holds it connects at
# once: while it connects, a ping asks for everything, and the first sync request of a new session is
# answered as a first sync (docs/NETWORK.md rule 71). Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed
# there, once and in order: at its timeout the place of its entry keeps what it had not acknowledged,
# the texts and their packets we send the group while it is away are added there, and all of it goes
# right after our peer info when it comes back; a ban drops it (docs/NETWORK.md rule 73). A public
# group keeps nothing, and the packets are as they were. Runs right after the gc join sync patch, on
# the text the patches above made. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_away_texts.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && if [ -n "$KHQ201_INSTRUMENT" ]; then python3 /root/work/patches/apply_khandaq_201_instrument.py toxcore/group_connection.c || exit 1; fi ; cd "$_s_"

# ------ set c-toxcore git commit hash ------
git_hash_for_toxcore=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_toxcore"":YY"
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
cd $_s_/c-toxcore/toxcore/ ; sed -i -e 's;^.*TOX_GIT_COMMIT_HASH.*$;#define TOX_GIT_COMMIT_HASH "'$git_hash_for_toxcore'";' tox.h
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
# ------ set c-toxcore git commit hash ------

cd $_s_/c-toxcore/;autoreconf -fi
rm -Rf "$_BLD_"
mkdir -p "$_BLD_"
cd "$_BLD_";$_s_/c-toxcore/configure \
    CFLAGS=" -DNDEBUG $DEBUG_TOXCORE_LOGGING -DTOX_CAPABILITIES_ACTIVE -D HW_CODEC_CONFIG_TRIFA -O3 -g -Wall -Wextra -funwind-tables -Wno-deprecated-declarations -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function --param=ssp-buffer-size=1 -fstack-protector-all" \
    --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
    --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
    --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot \
    --disable-testing --disable-rt


cd "$_BLD_";export V=1 VERBOSE=1;make -j $_CPUS_ || exit 1
cd "$_BLD_";make install
# KHANDAQ (NET-09): the JNI library gives toxcore a clock that counts the sleep through Tox_System
# (docs/NETWORK.md rule 65), which toxcore declares in a header its make install leaves out.
cp -av "$_s_"/c-toxcore/toxcore/tox_private.h "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include/tox/ || exit 1



# ----- get the source -----
rm -Rf $_s_/jni-c-toxcore
rm -Rf $_s_/trifa_src
mkdir -p $_s_/jni-c-toxcore
mkdir -p $_s_/trifa_src
cp -av /root/work/jni-c-toxcore $_s_/
# ----- get the source -----






# --- filter_audio ---
#cd $_s_/jni-c-toxcore/filter_audio; make clean; make
#cd $_s_/jni-c-toxcore/filter_audio; ls -hal
#cp -av $_s_/jni-c-toxcore/filter_audio/libfilteraudio.a "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/
#cp -av $_s_/jni-c-toxcore/filter_audio/filter_audio.h "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include/
# --- filter_audio ---







echo ""
echo ""
echo "compiling jni-c-toxcore ..."


## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------


# make certain warnings into errors!
# WARNS=' -Werror=div-by-zero -Werror=sign-compare -Werror=format=2 -Werror=implicit-function-declaration '

WARNS=''
add_flag()     { WARNS="$WARNS $@";               }

# Add all warning flags we can.
add_flag -Wall
add_flag -Wextra
add_flag -Weverything

# Disable specific warning flags for both C and C++.

# TODO(iphydf): Clean these up. Probably all of these are actual bugs.
add_flag -Wno-cast-align
# Very verbose, not very useful. This warns about things like int -> uint
# conversions that change sign without a cast and narrowing conversions.
add_flag -Wno-conversion
# TODO(iphydf): Check enum values when received from the user, then assume
# correctness and remove this suppression.
add_flag -Wno-covered-switch-default
# Due to clang's tolower() macro being recursive
# https://github.com/TokTok/c-toxcore/pull/481
add_flag -Wno-disabled-macro-expansion
# We don't put __attribute__ on the public API.
add_flag -Wno-documentation-deprecated-sync
# Bootstrap daemon does this.
add_flag -Wno-format-nonliteral
# struct Foo foo = {0}; is a common idiom.
add_flag -Wno-missing-field-initializers
# Useful sometimes, but we accept padding in structs for clarity.
# Reordering fields to avoid padding will reduce readability.
add_flag -Wno-padded
# This warns on things like _XOPEN_SOURCE, which we currently need (we
# probably won't need these in the future).
add_flag -Wno-reserved-id-macro
# TODO(iphydf): Clean these up. They are likely not bugs, but still
# potential issues and probably confusing.
add_flag -Wno-sign-compare
# Our use of mutexes results in a false positive, see 1bbe446.
add_flag -Wno-thread-safety-analysis
# File transfer code has this.
add_flag -Wno-type-limits
# Callbacks often don't use all their parameters.
add_flag -Wno-unused-parameter
# libvpx uses __attribute__((unused)) for "potentially unused" static
# functions to avoid unused static function warnings.
add_flag -Wno-used-but-marked-unused
# We use variable length arrays a lot.
add_flag -Wno-vla

# Disable specific warning flags for C++.

# Comma at end of enum is supported everywhere we run.
#add_cxx_flag -Wno-c++98-compat-pedantic
# TODO(iphydf): Stop using flexible array members.
#add_cxx_flag -Wno-c99-extensions
# We're C-compatible, so use C style casts.
#add_cxx_flag -Wno-old-style-cast

# Downgrade to warning so we still see it.
# add_flag -Wno-error=documentation-unknown-command
add_flag -Wno-documentation-unknown-command

add_flag -Wno-error=unreachable-code
add_flag -Wno-error=unused-variable


# added by Zoff
# add_flag -Wno-error=double-promotion
add_flag -Wno-double-promotion

# add_flag -Wno-error=missing-variable-declarations
add_flag -Wno-missing-variable-declarations

# add_flag -Wno-error=missing-prototypes
add_flag -Wno-missing-prototypes

add_flag -Wno-error=incompatible-pointer-types-discards-qualifiers
add_flag -Wno-error=deprecated-declarations

# add_flag -Wno-error=unused-macros
add_flag -Wno-unused-macros

#add_flag -Wno-error=bad-function-cast
add_flag -Wno-bad-function-cast

#add_flag -Wno-error=float-equal
add_flag -Wno-float-equal

#add_flag -Wno-error=cast-qual
add_flag -Wno-cast-qual

#add_flag -Wno-error=strict-prototypes
add_flag -Wno-strict-prototypes

#add_flag -Wno-error=gnu-statement-expression
add_flag -Wno-gnu-statement-expression

#add_flag -Wno-error=documentation
add_flag -Wno-documentation

# reactivate this later! ------------
# add_flag -Wno-error=pointer-sign
add_flag -Wno-pointer-sign
# reactivate this later! ------------


add_flag -Werror
add_flag -fdiagnostics-color=always


echo '#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wlanguage-extension-token"
#pragma GCC diagnostic ignored "-Wpedantic"
' > "$_NDK_"/sources/android/cpufeatures/cpu-features2.c
cat "$_NDK_"/sources/android/cpufeatures/cpu-features.c >> "$_NDK_"/sources/android/cpufeatures/cpu-features2.c
echo '#pragma GCC diagnostic pop
' >> "$_NDK_"/sources/android/cpufeatures/cpu-features2.c

## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------
## ---------------- clang flags ----------------










#    -Wall -Wextra
#    -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function \
#    -Wno-pointer-sign -Wno-unused-but-set-variable \

echo ""
echo ""
echo "-------- compiler version --------"
echo "-------- compiler version --------"
$GCC --version
echo "-------- compiler version --------"
echo "-------- compiler version --------"
echo ""
echo ""

git_hash_for_jni=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_jni"":YY"

set -x

cd $_s_/jni-c-toxcore/; export V=1;$GCC -O3 -g -shared \
    $WARNS \
    $ASAN_CLANG_FLAGS \
    -DGIT_HASH=\"$git_hash_for_jni\" \
    -funwind-tables -Wl,-soname,libjni-c-toxcore.so \
    jni-c-toxcore.c -o libjni-c-toxcore.so \
    -std=gnu99 -I"$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxcore.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxencryptsave.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxav.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libvpx.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libopus.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libsodium.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libx264.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libavcodec.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libavutil.a \
    coffeecatch.c coffeejni.c \
    -lm -llog "$_NDK_"/sources/android/cpufeatures/cpu-features2.c || exit 1

res=$?

echo "... done"


set +x

if [ $res -ne 0 ]; then
    echo "ERROR"
    exit 1
fi

echo ""
echo ""
ls -hal $_s_/jni-c-toxcore/libjni-c-toxcore.so


mkdir -p $CIRCLE_ARTIFACTS/android/libs/arm64-v8a/
cp -av $_s_/jni-c-toxcore/libjni-c-toxcore.so $CIRCLE_ARTIFACTS/android/libs/arm64-v8a/

$READELF -d $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -a $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -A $_s_/jni-c-toxcore/libjni-c-toxcore.so

file $_s_/jni-c-toxcore/libjni-c-toxcore.so

# --> /root/work//artefacts//android/libs/armeabi/libjni-c-toxcore.so

#### ARM64 build ###############################################





#### x86 build ###############################################



echo $_HOME_

export _SRC_=$_HOME_/x86_build/
export _INST_=$_HOME_/x86_inst/

echo $_SRC_
echo $_INST_

rm -Rf $_SRC_
rm -Rf $_INST_

mkdir -p $_SRC_
mkdir -p $_INST_




export _SDK_="$_INST_/sdk"
export _NDK_="$_INST_/ndk/"
export _BLD_="$_SRC_/build/"
export _CPUS_=$numcpus_

export _toolchain_="$_INST_/toolchains/"
export _s_="$_SRC_/"
export CF2=" -ftree-vectorize "
export CF3=" -funsafe-math-optimizations -ffast-math "
# ---- arm -----
export AND_TOOLCHAIN_ARCH="x86"
export AND_TOOLCHAIN_ARCH2="x86"
export AND_PATH="$_toolchain_/x86/bin:$ORIG_PATH_"
export AND_PKG_CONFIG_PATH="$_toolchain_/x86/sysroot/usr/lib/pkgconfig"
export AND_CC="$_toolchain_/x86/bin/i686-linux-android-clang"
export AND_AS="$_toolchain_/x86/bin/i686-linux-android-as"
export AND_GCC="$_toolchain_/x86/bin/i686-linux-android-clang"
export AND_CXX="$_toolchain_/x86/bin/i686-linux-android-clang++"
export AND_READELF="$_toolchain_/x86/bin/i686-linux-android-readelf"
export AND_ARTEFACT_DIR="x86"

export PATH="$_SDK_"/tools/bin:$ORIG_PATH_

export ANDROID_NDK_HOME="$_NDK_"
export ANDROID_HOME="$_SDK_"

alias sdkmanager="$_SDK_"/tools/bin/sdkmanager --sdk_root="$_SDK_"/tools

mkdir -p $_toolchain_
mkdir -p $AND_PKG_CONFIG_PATH
mkdir -p $WRKSPACEDIR

if [ "$full""x" == "1x" ]; then

    if [ "$download_full""x" == "1x" ]; then
        cd $WRKSPACEDIR
        redirect_cmd curl https://dl.google.com/android/repository/commandlinetools-linux-${_ANDROID_SDK_TOOLS}_latest.zip -o sdk.zip

        cd $WRKSPACEDIR
        # KHANDAQ (audit): https, not plaintext http (the ARM section already did; these three did not).
        redirect_cmd curl https://dl.google.com/android/repository/"$_ANDROID_NDK_FILE_" -o ndk.zip
    fi

    cd $WRKSPACEDIR
    # --- verfiy SDK package ---
    echo "$_ANDROID_DSK_HASH_"'  sdk.zip' \
        > sdk.zip.sha256
    sha256sum -c sdk.zip.sha256 || exit 1
    # --- verfiy SDK package ---
    redirect_cmd unzip sdk.zip
    mkdir -p "$_SDK_"
    mv cmdline-tools tools || true
    mv -v tools "$_SDK_"/
    yes | sdkmanager --licenses > /dev/null 2>&1

    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    redirect_cmd sdkmanager --update
    ANDROID_VERSION=26
    ANDROID_BUILD_TOOLS_VERSION=26.0.2
    sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
        "platforms;android-${ANDROID_VERSION}" \
        "platform-tools"
    ANDROID_VERSION=25
    redirect_cmd sdkmanager "platforms;android-${ANDROID_VERSION}"
    ANDROID_BUILD_TOOLS_VERSION=25.0.0
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}"

    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout;1.0.2"
    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout-solver;1.0.2"
    echo y | sdkmanager "build-tools;27.0.3"
    echo y | sdkmanager "platforms;android-27"
    # -- why is this not just called "cmake" ? --
    # cmake_pkg_name=$($ANDROID_HOME/tools/bin/sdkmanager --list --verbose|grep -i cmake| tail -n 1 | cut -d \| -f 1 |tr -d " ");
    echo y | sdkmanager "cmake;$_ANDOIRD_CMAKE_VER_"
    # -- why is this not just called "cmake" ? --
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries



    cd $WRKSPACEDIR
    # --- verfiy NDK package ---
    echo "$_ANDROID_NDK_HASH_"'  ndk.zip' \
        > ndk.zip.sha256
    sha256sum -c ndk.zip.sha256 || exit 1
    # --- verfiy NDK package ---
    redirect_cmd unzip ndk.zip
    rm -Rf "$_NDK_"
    mv -v "$_ANDROID_NDK_UNPACKDIR_" "$_NDK_"



    echo 'export ARTEFACT_DIR="$AND_ARTEFACT_DIR";export PATH="$AND_PATH";export PKG_CONFIG_PATH="$AND_PKG_CONFIG_PATH";export READELF="$AND_READELF";export GCC="$AND_GCC";export CC="$AND_CC";export CXX="$AND_CXX";export CPPFLAGS="";export LDFLAGS="";export TOOLCHAIN_ARCH="$AND_TOOLCHAIN_ARCH";export TOOLCHAIN_ARCH2="$AND_TOOLCHAIN_ARCH2"' > $_HOME_/pp
    chmod u+x $_HOME_/pp
    rm -Rf "$_s_"
    mkdir -p "$_s_"


    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    . $_HOME_/pp
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##


    mkdir -p "$PKG_CONFIG_PATH"
    redirect_cmd $_NDK_/build/tools/make_standalone_toolchain.py --arch "$TOOLCHAIN_ARCH" \
        --install-dir "$_toolchain_"/x86 --api 21 --force


    if [ "$build_yasm""x" == "1x" ]; then
        # --- YASM ---
        cd $_s_
        rm -Rf yasm
#        cd $_s_;git clone --depth=1 --branch=v1.3.0 https://github.com/yasm/yasm.git
#        cd $_s_/yasm/;autoreconf -fi
#        rm -Rf "$_BLD_"
#        mkdir -p "$_BLD_"
#        cd "$_BLD_";$_s_/yasm/configure --prefix="$_toolchain_"/x86/sysroot/usr \
#            --disable-shared --disable-soname-versions --host=x86 \
#            --with-sysroot="$_toolchain_"/x86/sysroot
#        cd "$_BLD_";make -j $_CPUS_ || exit 1
#        cd "$_BLD_";make install
#        echo $PATH
#        type -a yasm
        # --- YASM ---
    fi


    # --- NASM ---
#    cd $_s_
#    rm -Rf nasm
#    git clone http://repo.or.cz/nasm.git
#    cd $_s_/nasm
#    git checkout nasm-2.13.03
#    ./autogen.sh
#    ./configure --prefix=/ \
#    --host=i686-linux-android
#    make -j $_CPUS_
#    # seems man pages are not always built. but who needs those
#    touch nasm.1
#    touch ndisasm.1
#    make install
#    type -a nasm
#    nasm --version
    # --- NASM ---




    # --- LIBAV ---
    cd $_s_;git clone https://github.com/FFmpeg/FFmpeg libav
    cd $_s_/libav/; git checkout "$_FFMPEG_VERSION_" || exit 1
    khq_verify_git_commit "$_s_/libav" "$_FFMPEG_COMMIT_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";

    ECFLAGS="-Os -fpic "
    ELDFLAGS=""
    ARCH_SPECIFIC="--arch=x86 --cross-prefix=i686-linux-android- --enable-cross-compile"


    $_s_/libav/configure \
        --prefix="$_toolchain_"/x86/sysroot/usr \
        ${ARCH_SPECIFIC} \
        --target-os=android \
        --sysroot="$_toolchain_"/x86/sysroot \
        --extra-cflags="$ECFLAGS" \
        --extra-ldflags="$ELDFLAGS" \
        --disable-asm \
        --disable-shared --enable-static \
        --enable-pthreads \
        --disable-symver \
        --disable-devices --disable-programs \
        --disable-doc --disable-avdevice \
        --disable-swscale \
        --disable-network --disable-everything \
        --disable-bzlib \
        --disable-libxcb-shm \
        --disable-libxcb-xfixes \
        --enable-ffmpeg --enable-ffprobe \
        --enable-parser=h264 \
        --enable-runtime-cpudetect \
        --enable-jni \
        --enable-neon \
        --disable-mediacodec \
        --disable-decoder=h264_mediacodec \
        --enable-gpl --enable-decoder=h264 || exit 1
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBAV ---



    # --- X264 ---
    # export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    cd $_s_;git clone https://code.videolan.org/videolan/x264.git
    # KHANDAQ (audit): _X264_VERSION_ is already a full sha1, but the checkout must not fail silently --
    # without this the build would just continue on whatever the default branch happens to be.
    cd $_s_/x264/; git checkout "$_X264_VERSION_" || exit 1 # 0a84d986e7020f8344f00752e3600b9769cc1e85 # stable
    khq_verify_git_commit "$_s_/x264" "$_X264_VERSION_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";
    $_s_/x264/configure --prefix="$_toolchain_"/x86/sysroot/usr \
        --disable-opencl --enable-static \
        --disable-avs --disable-cli --enable-pic \
        --host=i686-linux-android \
        --disable-asm \
        --sysroot="$_toolchain_"/x86/sysroot

    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- X264 ---



    # --- LIBVPX ---
    cd $_s_;git clone --depth=1 --branch="$_VPX_VERSION_" https://github.com/webmproject/libvpx.git || exit 1
    khq_verify_git_commit "$_s_/libvpx" "$_VPX_COMMIT_"
    # KHANDAQ (audit #8): backport CVE-2024-5197 (integer overflow in vpx_img_alloc/vpx_img_wrap) onto the
    # pinned v1.8.0 as a targeted dimension guard — the upstream 1.14.x fix commits don't apply to 1.8.0's
    # long-diverged vpx_image.c. Reachable from an attacker-controlled decoded frame size. Fail-fast.
    cd $_s_/libvpx && patch -p1 < /root/work/patches/khandaq-libvpx-cve-2024-5197.patch || exit 1; cd $_s_
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
                export CFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
        $_s_/libvpx/configure \
          --prefix="$_toolchain_"/x86/sysroot/usr \
          --sdk-path="$_NDK_" \
          --disable-examples \
          --disable-unit-tests \
          --target=x86-android-gcc \
          --disable-mmx --disable-sse \
          --disable-sse2 --disable-sse3 --disable-ssse3 --disable-sse4_1 \
          --disable-runtime_cpu_detect \
          --size-limit=16384x16384 \
          --disable-onthefly-bitpacking \
          --enable-realtime-only \
          --enable-multi-res-encoding \
          --enable-temporal-denoising || exit 1

    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBVPX ---




    # --- OPUS ---
    cd $_s_;git clone --depth=1 --branch="$_OPUS_VERSION_" https://github.com/xiph/opus.git || exit 1
    khq_verify_git_commit "$_s_/opus" "$_OPUS_COMMIT_"
    cd $_s_/opus/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    $_s_/opus/configure --prefix="$_toolchain_"/x86/sysroot/usr \
        --disable-shared --disable-soname-versions --host=x86 \
        --enable-float-approx \
        --with-sysroot="$_toolchain_"/x86/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- OPUS ---
       


    # --- LIBSODIUM ---
    cd $_s_;rm -Rf libsodium ; git clone --depth=1 --branch="$_LIBSODIUM_VERSION_" https://github.com/jedisct1/libsodium.git || exit 1
    khq_verify_git_commit "$_s_/libsodium" "$_LIBSODIUM_COMMIT_"
    cd $_s_/libsodium/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 ";export CFLAGS=" -g -Os -march=i686 "
    $_s_/libsodium/configure --disable-asm --prefix="$_toolchain_"/x86/sysroot/usr \
        --disable-shared --disable-soname-versions --host=x86 \
        --with-sysroot="$_toolchain_"/x86/sysroot --disable-pie
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    export CFLAGS=" -g -O3 "
    # --- LIBSODIUM ---



fi


cd $_s_;rm -Rf c-toxcore

cd $_s_;git clone https://github.com/zoff99/c-toxcore c-toxcore
# KHANDAQ (audit): no fallback to the mutable branch. zoff99/zoxcore_local_fork has already moved past this
# pin, so a failed checkout used to silently build unreviewed upstream code into the shipped .so.
cd $_s_;cd c-toxcore;git checkout "2e7a0675c5fadc6c362e67cb66cc8925bdff8816" || exit 1
cd "$_s_"/c-toxcore && if [ -f /root/work/patches/apply_khandaq_partb.py ]; then python3 /root/work/patches/apply_khandaq_partb.py toxcore/onion_client.c || exit 1; else echo "KHANDAQ(#201 CI): apply_khandaq_partb.py absent -- skipping onion_client patch"; fi ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_patch.py toxcore/Messenger.c || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_media_resend.py toxcore/group_connection.c || exit 1 ; cd "$_s_"
# KHANDAQ (audit F2): bound the chroma copies in toxav_ngc_video_decode — a group peer sending a 4:4:4 SPS
# makes ffmpeg emit chroma planes as wide as luma and overflows the caller's u/v buffers. Fail-fast.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_ngc_chroma.py toxav/toxav.c || exit 1 ; cd "$_s_"
# KHANDAQ (2026-08-23): guard the audio payload length. Android clones c-toxcore fresh, so the fix
# made in the vendored iOS/desktop copies would otherwise never reach the shipped .so — same reason
# the libvpx CVE backport is applied here rather than committed. Fail-fast: a silent skip means an
# .so built without the fix while the build reports success.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_audio_length.py toxav/audio.c || exit 1 ; cd "$_s_"
# KHANDAQ (C1, audio loss concealment): a lost audio packet is decoded from the in-band FEC copy the next one
# carries, and that packet is played instead of dropped. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_audio_conceal.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C2, VP8 rate control): the VP8 encoder is given its time in its own units (0.1 ms), so its rate
# control meets the bitrate; Android keeps cpu-used 16. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_vp8_rate.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C3, video keyframe recovery): a damaged H264 frame is not decoded until a whole IDR (1.5 s at most),
# and the sender is asked for a keyframe. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_keyframe_wait.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (join by ID): a friend's invite can finish a join by group ID — Messenger.c stops dropping it,
# and gc_accept_invite() replaces the chat no peer has answered. The iOS copy of toxcore carries the
# same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_join_by_id.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (group search key): look a group up on the DHT by its chat id, not by a random key, so a
# join by chat id finds the members that are online (the Khandaq Community founder). The desktop and
# iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_group_search_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (FTV2 stale accept): toxcore's stale-receiver step (SEEK + ACCEPT) runs only for an FTV2
# transfer this side accepted and has not paused, so an offer waiting for the person no longer starts
# the sender and a paused transfer stays paused. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_ftv2_stale_accept.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc IPv6 MTU): every group packet we send is at most 1232 bytes of UDP payload, so it fits
# the IPv6 minimum MTU and a direct IPv6 path does not split it into IP fragments that get lost;
# chunks of up to 1372 bytes from a peer before this change are still accepted. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_ipv6_mtu.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.59, group files): a group member behind a gap catches up with a file. A fragment that
# comes out of order is kept and acknowledged, what is kept is taken in one go and acknowledged by its
# own id, and a kept copy of what then comes in order goes. The sending side is apply_khandaq_media_resend.py
# (#201) above. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_recv_gap.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc held broadcasts, inbox #75 and #78): a private message sent to a group member around a new handshake is
# not lost, and late copies of handshake datagrams no longer hold up a member that joins. A broadcast from a peer not
# yet confirmed is kept until it is, the messages a new handshake left unacknowledged go again after our peer info, a
# late copy of a handshake request no longer resets the connection, a late copy of the response no longer sets the
# receive id back, and a packet held in the send array counts as sent. KHANDAQ (gc held broadcasts, custom packets):
# the custom packets a new handshake left unacknowledged go again too, of the types whose receivers take a copy as
# they took the first. KHANDAQ (gc held broadcasts, private message length): a private message of 1372 bytes is taken.
# KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that does not fit leaves the next message id whole.
# Runs right after the receive gap patch, whose text it leaves as it is. The desktop and iOS copies of toxcore carry
# the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_held_broadcasts.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.60, group roaming): a group member whose address changes (Wi-Fi to mobile data) gets what
# we send it at its new address within seconds. It was sent everything at the old address until it
# timed us out a minute later, as its packets from the new one kept the connection direct. Nothing
# changes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_roaming.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_tcp_relays.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (wave 2, C2): toxcore counts the stalls of each TCP relay across its own reconnects, and the app
# can drop a relay that stalled twice within 600 s and carries no friend, so that relays that freeze do
# not keep the 3 onion slots for good. Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc deferred invite): a member restored from its save (a founder that restarted, say) stayed
# connecting with a member that had just joined, which dropped its invite request. The newcomer now keeps the
# request until the peer pings it or 15 s pass, and the restored member sends it again after its state. Nothing
# new goes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay never connected: after a
# handshake request sent out of band the requester numbered its acknowledgement 1, which the peer dropped as a copy of
# the request. What goes after such a request is numbered from 2 now, and an old requester's acknowledgement numbered 1
# is taken; and a saved peer that came back without an address keeps the one we had. Nothing new goes on the wire. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_oob_handshake.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, prompt ack): net_crypto acknowledges a lossless packet that comes at a slow pace in the pass that
# takes it, not with the request of every second: a text no longer waits up to 1 s for its acknowledgement, and its
# sender for the receipt. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_ack.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, quiet connection): a friend at rest is sent a request packet every 3 s, not every second, while
# nothing is missing either way, no call goes and no loss was seen within 60 s. Nothing changes on the wire. It runs
# after the prompt ack, whose acknowledgement it counts. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_quiet.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key keeps that address,
# as TokTok c-toxcore b66b8ded (PR #2938) has it. It lost it, and a node of the LAN that started again on the same
# port was pinged every 2 s for as long as it sent requests. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_key_switch.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT save): the DHT saves at most 2080 nodes and each of them once, as TokTok c-toxcore does since
# 03accfd9ca and 2f1b711a9c: a start that reaches only the LAN no longer saves its loaded nodes again. The nodes are
# packed one at a time, so that dht_save writes what dht_size counted. The format of the save does not change. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT close list): whether the close list holds a node a send nodes names is looked up in the whole close
# list, as ping_add does, not in the bucket of the node's key alone. A node back on its address with a new key keeps
# its entry in the bucket of the key before, so the close list asked it again after each send nodes that named it,
# once a second at most, for as long as it ran with that key. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_close_list.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (task 48, bounded reads): five calls of tox.h that count a list, or size the save, and write it under one
# lock, and only into room for all of it, for the reads of the JNI library on threads other than the tox thread
# (jni-c-toxcore/tox_reads.h, docs/NETWORK.md rule 63). Only the Android JNI library calls them. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc sig key): a group takes a handshake only when the encryption key of its sender is the one its
# signature key gives, as TokTok c-toxcore does since 76b9029950. Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (onion self): a node does not announce itself to its own DHT node, which a response may list
# among the nodes closest to its key, and takes it as a path node only while it holds none, so it is no hop
# of its own paths. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (alive count): toxcore counts the alive packets of each friend, the PACKET_ID_ALIVE that the
# toxcore of every client sends each friend it is linked with every 8 s, over all of the friend's
# links, and the JNI library reads the count of a friend (docs/NETWORK.md rule 69). Nothing changes on
# the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_alive_count.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (quiet links): after a pause of its loop, the JNI library has toxcore drop, before the first
# tox_iterate, each link that is up and that no alive packet of ours went to for 32 s, as the friend has
# dropped it by then (docs/NETWORK.md rule 70). Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc join sync): a member of a group back from its save while a peer still holds it connects at
# once: while it connects, a ping asks for everything, and the first sync request of a new session is
# answered as a first sync (docs/NETWORK.md rule 71). Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed
# there, once and in order: at its timeout the place of its entry keeps what it had not acknowledged,
# the texts and their packets we send the group while it is away are added there, and all of it goes
# right after our peer info when it comes back; a ban drops it (docs/NETWORK.md rule 73). A public
# group keeps nothing, and the packets are as they were. Runs right after the gc join sync patch, on
# the text the patches above made. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_away_texts.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && if [ -n "$KHQ201_INSTRUMENT" ]; then python3 /root/work/patches/apply_khandaq_201_instrument.py toxcore/group_connection.c || exit 1; fi ; cd "$_s_"

# ------ set c-toxcore git commit hash ------
git_hash_for_toxcore=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_toxcore"":YY"
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
cd $_s_/c-toxcore/toxcore/ ; sed -i -e 's;^.*TOX_GIT_COMMIT_HASH.*$;#define TOX_GIT_COMMIT_HASH "'$git_hash_for_toxcore'";' tox.h
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
# ------ set c-toxcore git commit hash ------

cd $_s_/c-toxcore/;autoreconf -fi
rm -Rf "$_BLD_"
mkdir -p "$_BLD_"
cd "$_BLD_";$_s_/c-toxcore/configure \
    CFLAGS=" -DNDEBUG $DEBUG_TOXCORE_LOGGING -DTOX_CAPABILITIES_ACTIVE -D HW_CODEC_CONFIG_TRIFA -O3 -g -Wall -Wextra -funwind-tables -Wl,--no-merge-exidx-entries -Wno-deprecated-declarations -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function --param=ssp-buffer-size=1 -fstack-protector-all" \
    --prefix="$_toolchain_"/x86/sysroot/usr \
    --disable-soname-versions --host=x86 \
    --with-sysroot="$_toolchain_"/x86/sysroot \
    --disable-testing --disable-rt


cd "$_BLD_";export V=1 VERBOSE=1;make -j $_CPUS_ || exit 1
cd "$_BLD_";make install
# KHANDAQ (NET-09): the JNI library gives toxcore a clock that counts the sleep through Tox_System
# (docs/NETWORK.md rule 65), which toxcore declares in a header its make install leaves out.
cp -av "$_s_"/c-toxcore/toxcore/tox_private.h "$_toolchain_"/x86/sysroot/usr/include/tox/ || exit 1



# ----- get the source -----
rm -Rf $_s_/jni-c-toxcore
rm -Rf $_s_/trifa_src
mkdir -p $_s_/jni-c-toxcore
mkdir -p $_s_/trifa_src
cp -av /root/work/jni-c-toxcore $_s_/
# ----- get the source -----






# --- filter_audio ---
#cd $_s_/jni-c-toxcore/filter_audio; make clean; make
#cd $_s_/jni-c-toxcore/filter_audio; ls -hal
#cp -av $_s_/jni-c-toxcore/filter_audio/libfilteraudio.a "$_toolchain_"/x86/sysroot/usr/lib/
#cp -av $_s_/jni-c-toxcore/filter_audio/filter_audio.h "$_toolchain_"/x86/sysroot/usr/include/
# --- filter_audio ---







echo ""
echo ""
echo "compiling jni-c-toxcore ..."

# make certain warnings into errors!
WARNS=' -Werror=div-by-zero -Werror=sign-compare -Werror=format=2 -Werror=implicit-function-declaration '

git_hash_for_jni=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_jni"":YY"

cd $_s_/jni-c-toxcore/; export V=1;$GCC -O3 -g -shared -Wall -Wextra \
    -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function \
    -Wno-pointer-sign -Wno-unused-but-set-variable \
    $WARNS \
    -DGIT_HASH=\"$git_hash_for_jni\" \
    -funwind-tables -Wl,--no-merge-exidx-entries -Wl,-soname,libjni-c-toxcore.so \
    jni-c-toxcore.c -o libjni-c-toxcore.so \
    -std=gnu99 -I"$_toolchain_"/x86/sysroot/usr/include \
    "$_toolchain_"/x86/sysroot/usr/lib/libtoxcore.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libtoxencryptsave.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libtoxav.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libvpx.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libopus.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libsodium.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libx264.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libavcodec.a \
    "$_toolchain_"/x86/sysroot/usr/lib/libavutil.a \
    coffeecatch.c coffeejni.c \
    -lm -llog "$_NDK_"/sources/android/cpufeatures/cpu-features.c || exit 1

res=$?

echo "... done"


if [ $res -ne 0 ]; then
    echo "ERROR"
    exit 1
fi

echo ""
echo ""
ls -hal $_s_/jni-c-toxcore/libjni-c-toxcore.so


mkdir -p $CIRCLE_ARTIFACTS/android/libs/x86/
cp -av $_s_/jni-c-toxcore/libjni-c-toxcore.so $CIRCLE_ARTIFACTS/android/libs/x86/

$READELF -d $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -a $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -A $_s_/jni-c-toxcore/libjni-c-toxcore.so

# --> /root/work//artefacts//android/libs/x86/libjni-c-toxcore.so

#### x86 build ###############################################





#### x86_64 build ###############################################



echo $_HOME_

export _SRC_=$_HOME_/x86_64_build/
export _INST_=$_HOME_/x86_64_inst/

echo $_SRC_
echo $_INST_

rm -Rf $_SRC_
rm -Rf $_INST_

mkdir -p $_SRC_
mkdir -p $_INST_




export _SDK_="$_INST_/sdk"
export _NDK_="$_INST_/ndk/"
export _BLD_="$_SRC_/build/"
export _CPUS_=$numcpus_

export _toolchain_="$_INST_/toolchains/"
export _s_="$_SRC_/"
export CF2=" -ftree-vectorize "
export CF3=" -funsafe-math-optimizations -ffast-math "
# ---- arm -----
export AND_TOOLCHAIN_ARCH="x86_64"
export AND_TOOLCHAIN_ARCH2="x86_64"
export AND_TOOLCHAIN_ARCH3="x86_64-linux-android"
export AND_PATH="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin:$ORIG_PATH_"
export AND_PKG_CONFIG_PATH="$_toolchain_/$AND_TOOLCHAIN_ARCH/sysroot/usr/lib/pkgconfig"
export AND_CC="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/x86_64-linux-android-clang"
export AND_CS="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/x86_64-linux-android-clang-as"
export AND_GCC="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/x86_64-linux-android-clang"
export AND_CXX="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/x86_64-linux-android-clang++"
export AND_READELF="$_toolchain_/$AND_TOOLCHAIN_ARCH/bin/x86_64-linux-android-readelf"
export AND_ARTEFACT_DIR="x86_64"

export PATH="$_SDK_"/tools/bin:$ORIG_PATH_

export ANDROID_NDK_HOME="$_NDK_"
export ANDROID_HOME="$_SDK_"

alias sdkmanager="$_SDK_"/tools/bin/sdkmanager --sdk_root="$_SDK_"/tools

mkdir -p $_toolchain_
mkdir -p $AND_PKG_CONFIG_PATH
mkdir -p $WRKSPACEDIR

if [ "$full""x" == "1x" ]; then

    if [ "$download_full""x" == "1x" ]; then
        cd $WRKSPACEDIR
        redirect_cmd curl https://dl.google.com/android/repository/commandlinetools-linux-${_ANDROID_SDK_TOOLS}_latest.zip -o sdk.zip

        cd $WRKSPACEDIR
        # KHANDAQ (audit): https, not plaintext http (the ARM section already did; these three did not).
        redirect_cmd curl https://dl.google.com/android/repository/"$_ANDROID_NDK_FILE_" -o ndk.zip
    fi

    cd $WRKSPACEDIR
    # --- verfiy SDK package ---
    echo "$_ANDROID_DSK_HASH_"'  sdk.zip' \
        > sdk.zip.sha256
    sha256sum -c sdk.zip.sha256 || exit 1
    # --- verfiy SDK package ---
    redirect_cmd unzip sdk.zip
    mkdir -p "$_SDK_"
    mv cmdline-tools tools || true
    mv -v tools "$_SDK_"/
    yes | sdkmanager --licenses > /dev/null 2>&1

    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    redirect_cmd sdkmanager --update
    ANDROID_VERSION=26
    ANDROID_BUILD_TOOLS_VERSION=26.0.2
    sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}" \
        "platforms;android-${ANDROID_VERSION}" \
        "platform-tools"
    ANDROID_VERSION=25
    redirect_cmd sdkmanager "platforms;android-${ANDROID_VERSION}"
    ANDROID_BUILD_TOOLS_VERSION=25.0.0
    redirect_cmd sdkmanager "build-tools;${ANDROID_BUILD_TOOLS_VERSION}"

    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout;1.0.2"
    echo y | sdkmanager "extras;m2repository;com;android;support;constraint;constraint-layout-solver;1.0.2"
    echo y | sdkmanager "build-tools;27.0.3"
    echo y | sdkmanager "platforms;android-27"
    # -- why is this not just called "cmake" ? --
    # cmake_pkg_name=$($ANDROID_HOME/tools/bin/sdkmanager --list --verbose|grep -i cmake| tail -n 1 | cut -d \| -f 1 |tr -d " ");
    echo y | sdkmanager "cmake;$_ANDOIRD_CMAKE_VER_"
    # -- why is this not just called "cmake" ? --
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries ------------------------------
    # Install Android Build Tool and Libraries



    cd $WRKSPACEDIR
    # --- verfiy NDK package ---
    echo "$_ANDROID_NDK_HASH_"'  ndk.zip' \
        > ndk.zip.sha256
    sha256sum -c ndk.zip.sha256 || exit 1
    # --- verfiy NDK package ---
    redirect_cmd unzip ndk.zip
    rm -Rf "$_NDK_"
    mv -v "$_ANDROID_NDK_UNPACKDIR_" "$_NDK_"



    echo 'export ARTEFACT_DIR="$AND_ARTEFACT_DIR";export PATH="$AND_PATH";export PKG_CONFIG_PATH="$AND_PKG_CONFIG_PATH";export READELF="$AND_READELF";export GCC="$AND_GCC";export CC="$AND_CC";export CXX="$AND_CXX";export CPPFLAGS="";export LDFLAGS="";export TOOLCHAIN_ARCH="$AND_TOOLCHAIN_ARCH";export TOOLCHAIN_ARCH2="$AND_TOOLCHAIN_ARCH2"' > $_HOME_/pp
    chmod u+x $_HOME_/pp
    rm -Rf "$_s_"
    mkdir -p "$_s_"


    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    . $_HOME_/pp
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##
    ## ------- init vars ------- ##


    mkdir -p "$PKG_CONFIG_PATH"
    redirect_cmd $_NDK_/build/tools/make_standalone_toolchain.py --arch "$TOOLCHAIN_ARCH" \
        --install-dir "$_toolchain_"/x86_64 --api 21 --force


    if [ "$build_yasm""x" == "1x" ]; then
        # --- YASM ---
        cd $_s_
        rm -Rf yasm
#        cd $_s_;git clone --depth=1 --branch=v1.3.0 https://github.com/yasm/yasm.git
#        cd $_s_/yasm/;autoreconf -fi
#        rm -Rf "$_BLD_"
#        mkdir -p "$_BLD_"
#        cd "$_BLD_";$_s_/yasm/configure --prefix="$_toolchain_"/x86/sysroot/usr \
#            --disable-shared --disable-soname-versions --host=x86 \
#            --with-sysroot="$_toolchain_"/x86/sysroot
#        cd "$_BLD_";make -j $_CPUS_ || exit 1
#        cd "$_BLD_";make install
#        echo $PATH
#        type -a yasm
        # --- YASM ---
    fi


    # --- NASM ---
#    cd $_s_
#    rm -Rf nasm
#    git clone http://repo.or.cz/nasm.git
#    cd $_s_/nasm
#    git checkout nasm-2.13.03
#    ./autogen.sh
#    ./configure --prefix=/ \
#    --host=i686-linux-android
#    make -j $_CPUS_
#    # seems man pages are not always built. but who needs those
#    touch nasm.1
#    touch ndisasm.1
#    make install
#    type -a nasm
#    nasm --version
    # --- NASM ---




    # --- LIBAV ---
    cd $_s_;git clone https://github.com/FFmpeg/FFmpeg libav
    cd $_s_/libav/; git checkout "$_FFMPEG_VERSION_" || exit 1
    khq_verify_git_commit "$_s_/libav" "$_FFMPEG_COMMIT_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";

    ECFLAGS="-Os -fpic "
    ELDFLAGS=""
    ARCH_SPECIFIC="--arch=x86_64 --cross-prefix=x86_64-linux-android- --enable-cross-compile"


    $_s_/libav/configure \
        --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        ${ARCH_SPECIFIC} \
        --target-os=android \
        --sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot \
        --extra-cflags="$ECFLAGS" \
        --extra-ldflags="$ELDFLAGS" \
        --disable-asm \
        --disable-shared --enable-static \
        --enable-pthreads \
        --disable-symver \
        --disable-devices --disable-programs \
        --disable-doc --disable-avdevice \
        --disable-swscale \
        --disable-network --disable-everything \
        --disable-bzlib \
        --disable-libxcb-shm \
        --disable-libxcb-xfixes \
        --enable-ffmpeg --enable-ffprobe \
        --enable-parser=h264 \
        --enable-runtime-cpudetect \
        --enable-jni \
        --enable-neon \
        --disable-mediacodec \
        --disable-decoder=h264_mediacodec \
        --enable-gpl --enable-decoder=h264 || exit 1
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBAV ---



    # --- X264 ---
    # export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    cd $_s_;git clone https://code.videolan.org/videolan/x264.git
    # KHANDAQ (audit): _X264_VERSION_ is already a full sha1, but the checkout must not fail silently --
    # without this the build would just continue on whatever the default branch happens to be.
    cd $_s_/x264/; git checkout "$_X264_VERSION_" || exit 1 # 0a84d986e7020f8344f00752e3600b9769cc1e85 # stable
    khq_verify_git_commit "$_s_/x264" "$_X264_VERSION_"
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";
    $_s_/x264/configure --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-opencl --enable-static \
        --disable-avs --disable-cli --enable-pic \
        --host="$AND_TOOLCHAIN_ARCH3" \
        --disable-asm \
        --sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot

    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- X264 ---



    # --- LIBVPX ---
    cd $_s_;git clone --depth=1 --branch="$_VPX_VERSION_" https://github.com/webmproject/libvpx.git || exit 1
    khq_verify_git_commit "$_s_/libvpx" "$_VPX_COMMIT_"
    # KHANDAQ (audit #8): backport CVE-2024-5197 (integer overflow in vpx_img_alloc/vpx_img_wrap) onto the
    # pinned v1.8.0 as a targeted dimension guard — the upstream 1.14.x fix commits don't apply to 1.8.0's
    # long-diverged vpx_image.c. Reachable from an attacker-controlled decoded frame size. Fail-fast.
    cd $_s_/libvpx && patch -p1 < /root/work/patches/khandaq-libvpx-cve-2024-5197.patch || exit 1; cd $_s_
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
                export CFLAGS=" -g -O3 $CF2 $CF3 -I${_NDK_}/sources/android/cpufeatures "; \
        $_s_/libvpx/configure \
          --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
          --sdk-path="$_NDK_" \
          --disable-examples \
          --disable-unit-tests \
          --target=x86_64-android-gcc \
          --enable-runtime_cpu_detect \
          --size-limit=16384x16384 \
          --disable-onthefly-bitpacking \
          --enable-realtime-only \
          --enable-multi-res-encoding \
          --enable-temporal-denoising || exit 1

#          --disable-mmx --disable-sse \
#          --disable-sse2 --disable-sse3 --disable-ssse3 --disable-sse4_1 \


    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- LIBVPX ---




    # --- OPUS ---
    cd $_s_;git clone --depth=1 --branch="$_OPUS_VERSION_" https://github.com/xiph/opus.git || exit 1
    khq_verify_git_commit "$_s_/opus" "$_OPUS_COMMIT_"
    cd $_s_/opus/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 $CF2 ";export CFLAGS=" -g -O3 $CF2 "
    $_s_/opus/configure --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-shared --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
        --enable-float-approx \
        --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    # --- OPUS ---



    # --- LIBSODIUM ---
    cd $_s_;rm -Rf libsodium ; git clone --depth=1 --branch="$_LIBSODIUM_VERSION_" https://github.com/jedisct1/libsodium.git || exit 1
    khq_verify_git_commit "$_s_/libsodium" "$_LIBSODIUM_COMMIT_"
    cd $_s_/libsodium/;autoreconf -fi
    rm -Rf "$_BLD_"
    mkdir -p "$_BLD_"
    cd "$_BLD_";export CXXFLAGS=" -g -O3 ";export CFLAGS=" -g -Os -march=westmere "
    $_s_/libsodium/configure --disable-asm --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
        --disable-shared --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
        --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot --disable-pie
    cd "$_BLD_";make -j $_CPUS_ || exit 1
    cd "$_BLD_";make install
    export CFLAGS=" -g -O3 "
    # --- LIBSODIUM ---



fi


cd $_s_;rm -Rf c-toxcore

cd $_s_;git clone https://github.com/zoff99/c-toxcore c-toxcore
# KHANDAQ (audit): no fallback to the mutable branch. zoff99/zoxcore_local_fork has already moved past this
# pin, so a failed checkout used to silently build unreviewed upstream code into the shipped .so.
cd $_s_;cd c-toxcore;git checkout "2e7a0675c5fadc6c362e67cb66cc8925bdff8816" || exit 1
cd "$_s_"/c-toxcore && if [ -f /root/work/patches/apply_khandaq_partb.py ]; then python3 /root/work/patches/apply_khandaq_partb.py toxcore/onion_client.c || exit 1; else echo "KHANDAQ(#201 CI): apply_khandaq_partb.py absent -- skipping onion_client patch"; fi ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_patch.py toxcore/Messenger.c || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_media_resend.py toxcore/group_connection.c || exit 1 ; cd "$_s_"
# KHANDAQ (audit F2): bound the chroma copies in toxav_ngc_video_decode — a group peer sending a 4:4:4 SPS
# makes ffmpeg emit chroma planes as wide as luma and overflows the caller's u/v buffers. Fail-fast.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_ngc_chroma.py toxav/toxav.c || exit 1 ; cd "$_s_"
# KHANDAQ (2026-08-23): guard the audio payload length. Android clones c-toxcore fresh, so the fix
# made in the vendored iOS/desktop copies would otherwise never reach the shipped .so — same reason
# the libvpx CVE backport is applied here rather than committed. Fail-fast: a silent skip means an
# .so built without the fix while the build reports success.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_audio_length.py toxav/audio.c || exit 1 ; cd "$_s_"
# KHANDAQ (C1, audio loss concealment): a lost audio packet is decoded from the in-band FEC copy the next one
# carries, and that packet is played instead of dropped. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_audio_conceal.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C2, VP8 rate control): the VP8 encoder is given its time in its own units (0.1 ms), so its rate
# control meets the bitrate; Android keeps cpu-used 16. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_vp8_rate.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (C3, video keyframe recovery): a damaged H264 frame is not decoded until a whole IDR (1.5 s at most),
# and the sender is asked for a keyframe. The desktop copy of toxcore carries the same text
# (scripts/check-toxav-calls.py). Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_toxav_keyframe_wait.py toxav || exit 1 ; cd "$_s_"
# KHANDAQ (join by ID): a friend's invite can finish a join by group ID — Messenger.c stops dropping it,
# and gc_accept_invite() replaces the chat no peer has answered. The iOS copy of toxcore carries the
# same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_join_by_id.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (group search key): look a group up on the DHT by its chat id, not by a random key, so a
# join by chat id finds the members that are online (the Khandaq Community founder). The desktop and
# iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_group_search_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (FTV2 stale accept): toxcore's stale-receiver step (SEEK + ACCEPT) runs only for an FTV2
# transfer this side accepted and has not paused, so an offer waiting for the person no longer starts
# the sender and a paused transfer stays paused. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_ftv2_stale_accept.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc IPv6 MTU): every group packet we send is at most 1232 bytes of UDP payload, so it fits
# the IPv6 minimum MTU and a direct IPv6 path does not split it into IP fragments that get lost;
# chunks of up to 1372 bytes from a peer before this change are still accepted. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_ipv6_mtu.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.59, group files): a group member behind a gap catches up with a file. A fragment that
# comes out of order is kept and acknowledged, what is kept is taken in one go and acknowledged by its
# own id, and a kept copy of what then comes in order goes. The sending side is apply_khandaq_media_resend.py
# (#201) above. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_recv_gap.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc held broadcasts, inbox #75 and #78): a private message sent to a group member around a new handshake is
# not lost, and late copies of handshake datagrams no longer hold up a member that joins. A broadcast from a peer not
# yet confirmed is kept until it is, the messages a new handshake left unacknowledged go again after our peer info, a
# late copy of a handshake request no longer resets the connection, a late copy of the response no longer sets the
# receive id back, and a packet held in the send array counts as sent. KHANDAQ (gc held broadcasts, custom packets):
# the custom packets a new handshake left unacknowledged go again too, of the types whose receivers take a copy as
# they took the first. KHANDAQ (gc held broadcasts, private message length): a private message of 1372 bytes is taken.
# KHANDAQ (gc held broadcasts, fragment ids): a packet in fragments that does not fit leaves the next message id whole.
# Runs right after the receive gap patch, whose text it leaves as it is. The desktop and iOS copies of toxcore carry
# the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_held_broadcasts.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (0.2.60, group roaming): a group member whose address changes (Wi-Fi to mobile data) gets what
# we send it at its new address within seconds. It was sent everything at the old address until it
# timed us out a minute later, as its packets from the new one kept the connection direct. Nothing
# changes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_roaming.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_tcp_relays.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (wave 2, C2): toxcore counts the stalls of each TCP relay across its own reconnects, and the app
# can drop a relay that stalled twice within 600 s and carries no friend, so that relays that freeze do
# not keep the 3 onion slots for good. Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_tcp_stalls.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc deferred invite): a member restored from its save (a founder that restarted, say) stayed
# connecting with a member that had just joined, which dropped its invite request. The newcomer now keeps the
# request until the peer pings it or 15 s pass, and the restored member sends it again after its state. Nothing
# new goes on the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_deferred_invite.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay never connected: after a
# handshake request sent out of band the requester numbered its acknowledgement 1, which the peer dropped as a copy of
# the request. What goes after such a request is numbered from 2 now, and an old requester's acknowledgement numbered 1
# is taken; and a saved peer that came back without an address keeps the one we had. Nothing new goes on the wire. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_oob_handshake.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, prompt ack): net_crypto acknowledges a lossless packet that comes at a slow pace in the pass that
# takes it, not with the request of every second: a text no longer waits up to 1 s for its acknowledgement, and its
# sender for the receipt. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_ack.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (PWR-01, quiet connection): a friend at rest is sent a request packet every 3 s, not every second, while
# nothing is missing either way, no call goes and no loss was seen within 60 s. Nothing changes on the wire. It runs
# after the prompt ack, whose acknowledgement it counts. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_net_crypto_quiet.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key keeps that address,
# as TokTok c-toxcore b66b8ded (PR #2938) has it. It lost it, and a node of the LAN that started again on the same
# port was pinged every 2 s for as long as it sent requests. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_key_switch.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT save): the DHT saves at most 2080 nodes and each of them once, as TokTok c-toxcore does since
# 03accfd9ca and 2f1b711a9c: a start that reaches only the LAN no longer saves its loaded nodes again. The nodes are
# packed one at a time, so that dht_save writes what dht_size counted. The format of the save does not change. The
# desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_save.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (DHT close list): whether the close list holds a node a send nodes names is looked up in the whole close
# list, as ping_add does, not in the bucket of the node's key alone. A node back on its address with a new key keeps
# its entry in the bucket of the key before, so the close list asked it again after each send nodes that named it,
# once a second at most, for as long as it ran with that key. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_dht_close_list.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (task 48, bounded reads): five calls of tox.h that count a list, or size the save, and write it under one
# lock, and only into room for all of it, for the reads of the JNI library on threads other than the tox thread
# (jni-c-toxcore/tox_reads.h, docs/NETWORK.md rule 63). Only the Android JNI library calls them. Fail-fast, like the
# patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_bounded_reads.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc sig key): a group takes a handshake only when the encryption key of its sender is the one its
# signature key gives, as TokTok c-toxcore does since 76b9029950. Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_sig_key.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (onion self): a node does not announce itself to its own DHT node, which a response may list
# among the nodes closest to its key, and takes it as a path node only while it holds none, so it is no hop
# of its own paths. Nothing changes on the wire. The desktop and iOS copies of toxcore carry the same
# change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_onion_self.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (alive count): toxcore counts the alive packets of each friend, the PACKET_ID_ALIVE that the
# toxcore of every client sends each friend it is linked with every 8 s, over all of the friend's
# links, and the JNI library reads the count of a friend (docs/NETWORK.md rule 69). Nothing changes on
# the wire. The desktop and iOS copies of toxcore carry the same change. Fail-fast, like the patches
# above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_alive_count.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (quiet links): after a pause of its loop, the JNI library has toxcore drop, before the first
# tox_iterate, each link that is up and that no alive packet of ours went to for 32 s, as the friend has
# dropped it by then (docs/NETWORK.md rule 70). Nothing changes on the wire. The desktop and iOS copies of
# toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_quiet_links.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc join sync): a member of a group back from its save while a peer still holds it connects at
# once: while it connects, a ping asks for everything, and the first sync request of a new session is
# answered as a first sync (docs/NETWORK.md rule 71). Nothing changes on the wire. The desktop and iOS
# copies of toxcore carry the same change. Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_join_sync.py toxcore || exit 1 ; cd "$_s_"
# KHANDAQ (gc away texts): a member back in a private group within 15 minutes gets what it missed
# there, once and in order: at its timeout the place of its entry keeps what it had not acknowledged,
# the texts and their packets we send the group while it is away are added there, and all of it goes
# right after our peer info when it comes back; a ban drops it (docs/NETWORK.md rule 73). A public
# group keeps nothing, and the packets are as they were. Runs right after the gc join sync patch, on
# the text the patches above made. The desktop and iOS copies of toxcore carry the same change.
# Fail-fast, like the patches above.
cd "$_s_"/c-toxcore && python3 /root/work/patches/apply_khandaq_gc_away_texts.py toxcore || exit 1 ; cd "$_s_"
cd "$_s_"/c-toxcore && if [ -n "$KHQ201_INSTRUMENT" ]; then python3 /root/work/patches/apply_khandaq_201_instrument.py toxcore/group_connection.c || exit 1; fi ; cd "$_s_"

# ------ set c-toxcore git commit hash ------
git_hash_for_toxcore=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_toxcore"":YY"
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
cd $_s_/c-toxcore/toxcore/ ; sed -i -e 's;^.*TOX_GIT_COMMIT_HASH.*$;#define TOX_GIT_COMMIT_HASH "'$git_hash_for_toxcore'";' tox.h
cat $_s_/c-toxcore/toxcore/tox.h | grep 'TOX_GIT_COMMIT_HASH'
# ------ set c-toxcore git commit hash ------

cd $_s_/c-toxcore/;autoreconf -fi
rm -Rf "$_BLD_"
mkdir -p "$_BLD_"
cd "$_BLD_";$_s_/c-toxcore/configure \
    CFLAGS=" -DNDEBUG $DEBUG_TOXCORE_LOGGING -DTOX_CAPABILITIES_ACTIVE -D HW_CODEC_CONFIG_TRIFA -O3 -g -Wall -Wextra -funwind-tables -Wno-deprecated-declarations -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function --param=ssp-buffer-size=1 -fstack-protector-all" \
    --prefix="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr \
    --disable-soname-versions --host="$AND_TOOLCHAIN_ARCH3" \
    --with-sysroot="$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot \
    --disable-testing --disable-rt


cd "$_BLD_";export V=1 VERBOSE=1;make -j $_CPUS_ || exit 1
cd "$_BLD_";make install
# KHANDAQ (NET-09): the JNI library gives toxcore a clock that counts the sleep through Tox_System
# (docs/NETWORK.md rule 65), which toxcore declares in a header its make install leaves out.
cp -av "$_s_"/c-toxcore/toxcore/tox_private.h "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include/tox/ || exit 1



# ----- get the source -----
rm -Rf $_s_/jni-c-toxcore
rm -Rf $_s_/trifa_src
mkdir -p $_s_/jni-c-toxcore
mkdir -p $_s_/trifa_src
cp -av /root/work/jni-c-toxcore $_s_/
# ----- get the source -----






# --- filter_audio ---
#cd $_s_/jni-c-toxcore/filter_audio; make clean; make
#cd $_s_/jni-c-toxcore/filter_audio; ls -hal
#cp -av $_s_/jni-c-toxcore/filter_audio/libfilteraudio.a "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/
#cp -av $_s_/jni-c-toxcore/filter_audio/filter_audio.h "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include/
# --- filter_audio ---







echo ""
echo ""
echo "compiling jni-c-toxcore ..."

# make certain warnings into errors!
WARNS=' -Werror=div-by-zero -Werror=sign-compare -Werror=format=2 -Werror=implicit-function-declaration '

git_hash_for_jni=$(git rev-parse --verify --short=8 HEAD 2>/dev/null|tr -dc '[A-Fa-f0-9]' 2>/dev/null)
echo "XX:""$git_hash_for_jni"":YY"

cd $_s_/jni-c-toxcore/; export V=1;$GCC -O3 -g -shared -Wall -Wextra \
    -Wno-unused-parameter -Wno-unused-variable -Wno-unused-function \
    -Wno-pointer-sign -Wno-unused-but-set-variable \
    $WARNS \
    -DGIT_HASH=\"$git_hash_for_jni\" \
    -funwind-tables -Wl,--no-merge-exidx-entries -Wl,-soname,libjni-c-toxcore.so \
    jni-c-toxcore.c -o libjni-c-toxcore.so \
    -std=gnu99 -I"$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/include \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxcore.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxencryptsave.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libtoxav.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libvpx.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libopus.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libsodium.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libx264.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libavcodec.a \
    "$_toolchain_"/"$AND_TOOLCHAIN_ARCH"/sysroot/usr/lib/libavutil.a \
    coffeecatch.c coffeejni.c \
    -lm -llog "$_NDK_"/sources/android/cpufeatures/cpu-features.c || exit 1

res=$?

echo "... done"


if [ $res -ne 0 ]; then
    echo "ERROR"
    exit 1
fi

echo ""
echo ""
ls -hal $_s_/jni-c-toxcore/libjni-c-toxcore.so


mkdir -p $CIRCLE_ARTIFACTS/android/libs/x86_64/
cp -av $_s_/jni-c-toxcore/libjni-c-toxcore.so $CIRCLE_ARTIFACTS/android/libs/x86_64/

$READELF -d $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -a $_s_/jni-c-toxcore/libjni-c-toxcore.so
$READELF -A $_s_/jni-c-toxcore/libjni-c-toxcore.so

# --> /root/work//artefacts//android/libs/x86/libjni-c-toxcore.so

#### x86_64 build ###############################################

file $CIRCLE_ARTIFACTS/android/libs/armeabi/libjni-c-toxcore.so
file $CIRCLE_ARTIFACTS/android/libs/arm64-v8a/libjni-c-toxcore.so

ls -hal $CIRCLE_ARTIFACTS/android/libs/armeabi/libjni-c-toxcore.so || exit 1
ls -hal $CIRCLE_ARTIFACTS/android/libs/arm64-v8a/libjni-c-toxcore.so || exit 1
ls -hal $CIRCLE_ARTIFACTS/android/libs/x86/libjni-c-toxcore.so || exit 1
ls -hal $CIRCLE_ARTIFACTS/android/libs/x86_64/libjni-c-toxcore.so || exit 1


pwd

ELAPSED_TIME=$(($SECONDS - $START_TIME))

echo "compile time: $(($ELAPSED_TIME/60)) min $(($ELAPSED_TIME%60)) sec"

