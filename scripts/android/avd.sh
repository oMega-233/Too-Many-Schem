#!/usr/bin/env bash
# Run from a Linux checkout. All generated files, including the Android home, are local.
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
repo=$(realpath "$src/../..")
work=$repo/.gradle/android-test
mkdir -p "$work"
cd "$work"
export ANDROID_HOME=$work/sdk ANDROID_AVD_HOME=$work/avds ANDROID_USER_HOME=$work/home
export ANDROID_SERIAL=emulator-5586 ANDROID_SDK_ROOT=$ANDROID_HOME
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH
export HOME=$ANDROID_USER_HOME
api=$repo/build/api/mindustry-160.9.jar
mod=$repo/build/libs/too-many-schem-dexed.jar
game=io.anuke.mindustry
bt=$ANDROID_HOME/android-15
library=fixtures

fetch() {
    local url=$1 hash=$2 path=$3
    if [[ ! -f $path ]]; then
        curl -fLsS --retry 2 "$url" -o "$path.tmp"
        echo "$hash  $path.tmp" | sha256sum --check -
        mv "$path.tmp" "$path"
    else
        echo "$hash  $path" | sha256sum --check -
    fi
}

setup() {
    local base=https://dl.google.com/android/repository
    mkdir -p sdk/system-images/android-34/default home avds/TMS34.avd
    fetch "$base/emulator-linux_x64-16970787.zip" a4405349d8a9c52136ab7861e5331dc40e85574bd91cb8889a298a2ff4c52e26 emulator.zip
    fetch "$base/platform-tools_r37.0.3-linux.zip" 214548146cadb2ca3508143d8a1d4be4c59de5bb837253e3ede89ed74cf450d1 tools.zip
    fetch "$base/build-tools_r35_linux.zip" bd3a4966912eb8b30ed0d00b0cda6b6543b949d5ffe00bea54c04c81e1561d88 build.zip
    fetch "$base/sys-img/android/x86_64-34_r04.zip" b57f6386af25b0fe5488e77196b43c03778c6760e6f4311611d090391b9cb2b3 image.zip
    fetch "$base/platform-26_r02.zip" 2aafa7d19c5e9c4b643ee6ade3d85ef89dc2f79e8383efdb9baf7fddad74b52a platform.zip
    fetch "https://f-droid.org/repo/io.anuke.mindustry_1119.apk" fbd76a21d340e2de2cad165b9b274dec5cc19334ac035ac385158ed224d3cd4e game.apk
    for archive in emulator tools build; do unzip -qn "$archive.zip" -d sdk; done
    unzip -qn image.zip -d sdk/system-images/android-34/default
    unzip -p platform.zip android-8.0.0/android.jar > android.jar
    printf 'avd.ini.encoding=UTF-8\npath=%s/avds/TMS34.avd\ntarget=android-34\n' "$work" > avds/TMS34.ini
    if [[ ! -f avds/TMS34.avd/config.ini ]]; then
        cp "$src/config.ini" avds/TMS34.avd/
    fi
}

device() {
    [[ $(adb emu avd name | tr -d '\r' | head -1) == TMS34 ]] || { echo "Expected the disposable TMS34 emulator" >&2; exit 1; }
    [[ $(adb shell getprop ro.kernel.qemu) == 1 ]]
}

compile_probes() {
    mkdir -p gestures/dex probe/classes probe/dex
    javac -cp "$api:$mod" -d probe/classes "$src"/{Fixtures,SceneProbe}.java
    java -cp "probe/classes:$api:$mod" tms.test.Fixtures
    "$bt/d8" --min-api 26 --lib android.jar --classpath "$api" --classpath "$mod" --output probe/dex probe/classes/tms/test/SceneProbe*.class
    cat >probe/dex/mod.hjson <<'META'
name: tms-scene-observer
java: true
hidden: true
minGameVersion: 160.9
main: tms.test.SceneProbe
dependencies: [schematic-library]
META
    jar cf probe.jar -C probe/dex .
    javac --release 11 -cp android.jar -d gestures "$src/Gestures.java"
    "$bt/d8" --min-api 26 --lib android.jar --output gestures/dex gestures/tms/test/Gestures.class
    "$bt/aapt" package -f -M "$src/AndroidManifest.xml" -I android.jar -F gestures/unsigned.apk gestures/dex
    if [[ ! -f gestures/test.jks ]]; then
        keytool -genkeypair -keystore gestures/test.jks -alias android -keyalg RSA -dname CN=Test -validity 365 -storepass android -keypass android
    fi
    "$bt/apksigner" sign --ks gestures/test.jks --ks-pass pass:android --out gestures/gestures.apk gestures/unsigned.apk
}

provision() {
    device
    # shellcheck disable=SC2016  # getprop runs in the guest.
    timeout 180 adb shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
    adb shell 'svc wifi disable; svc data disable'
    compile_probes
    adb install --no-incremental -r game.apk
    adb install --no-incremental -r -t gestures/gestures.apk
    # Only this dedicated emulator package is reset. Android must own its external files.
    adb shell pm clear "$game" | grep Success
    adb root
    adb wait-for-device
    local dest=/data/media/0/Android/data/$game/files owner
    owner=$(adb shell "stat -c %u /data/user/0/$game")
    [[ $owner =~ ^[0-9]+$ && $owner -ge 10000 ]]
    adb shell "mkdir -p $dest/mods $dest/schematics"
    adb push "$mod" "$dest/mods/too-many-schem.jar"
    adb push probe.jar "$dest/mods/"
    adb push "$library/." "$dest/schematics/"
    adb shell "chown -R $owner:1078 /data/media/0/Android/data/$game"
    adb unroot
    adb wait-for-device
    adb push incoming.zip /sdcard/Download/
    adb shell 'settings put secure immersive_mode_confirmations confirmed; wm size reset; wm density reset;
        wm user-rotation lock 0; input keyevent 82; settings put global window_animation_scale 0;
        settings put global transition_animation_scale 0; settings put global animator_duration_scale 0'
    adb shell am start -n "$game/mindustry.android.AndroidLauncher"
}

case ${1:-} in
    setup) setup ;;
    boot|boot-wsl|boot-wsl-host)
        adb start-server
        args=(-avd TMS34 -port 5586 -no-window -no-audio -no-snapshot -no-boot-anim
            -accel on -memory 3072 -cores 4 -no-metrics)
        renderer=()
        if [[ $1 == boot-wsl-host ]]; then
            args+=(-gpu host -feature -Vulkan)
            renderer=(DISPLAY="${DISPLAY:?WSLg required}" LD_LIBRARY_PATH=/usr/lib/wsl/lib
                GALLIUM_DRIVER=d3d12 MESA_LOADER_DRIVER_OVERRIDE=d3d12
                MESA_D3D12_DEFAULT_ADAPTER_NAME="${MESA_D3D12_DEFAULT_ADAPTER_NAME:-}")
        else
            args+=(-gpu swiftshader)
        fi
        if [[ $1 != boot ]]; then
            # Grant KVM for this unprivileged emulator only. No account or device mode changes.
            kvm=$(getent group kvm | cut -d: -f3)
            exec wsl.exe -d "${WSL_DISTRO_NAME:?}" -u root --cd "$work" --exec /usr/bin/setpriv \
                --reuid="$(id -u)" --regid="$(id -g)" --groups="$(id -g),$kvm" --reset-env \
                /usr/bin/env ANDROID_HOME="$ANDROID_HOME" ANDROID_SDK_ROOT="$ANDROID_HOME" \
                ANDROID_AVD_HOME="$ANDROID_AVD_HOME" ANDROID_USER_HOME="$ANDROID_USER_HOME" \
                HOME="$HOME" "${renderer[@]}" "$ANDROID_HOME/emulator/emulator" "${args[@]}"
        fi
        exec emulator "${args[@]}" ;;
    provision) provision ;;
    benchmark-library)
        library=$(realpath "${2:?Supply a directory containing only test MSCH files}")
        [[ -d $library && -z $(find "$library" ! -type d ! \( -type f -iname '*.msch' \) -print -quit) ]] ||
            { echo "Expected only MSCH files and subdirectories" >&2; exit 1; }
        provision
        adb shell wm user-rotation lock 1 ;;
    test)
        device
        # Rewritten MSCH files are owner-readable only. The game keeps its normal UID.
        adb root
        trap 'adb unroot' EXIT
        adb wait-for-device
        python3 "$src/test.py" ;;
    stop) device; adb emu kill ;;
    *) echo "Usage: $0 setup|boot|boot-wsl|boot-wsl-host|provision|benchmark-library ABSOLUTE_PATH|test|stop" >&2; exit 2 ;;
esac
