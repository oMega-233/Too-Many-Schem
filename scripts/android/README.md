# Android touch tests

Use an x86-64 Linux machine with KVM, a JDK 21, Python 3.10+, curl and unzip.
Run from the repository root. The Android SDK archives, Android 14 AOSP image,
Mindustry 160.9 APK, disposable device, signing key and results stay under
`.gradle/android-test/`. Use the SDK components under their applicable licenses.

```sh
scripts/android/avd.sh setup
./gradlew -PandroidJar="$PWD/.gradle/android-test/android.jar" androidMod
scripts/android/avd.sh boot    # leave running in the first terminal
```

On WSL2, if the user lacks the KVM group, use `boot-wsl` instead of `boot`.
This explicitly uses the distro's root account for setpriv and drops privileges
before starting the emulator. It adds the KVM group only to that process.

For a separate WSLg hardware run, use
`MESA_D3D12_DEFAULT_ADAPTER_NAME=NVIDIA scripts/android/avd.sh boot-wsl-host`
with the appropriate adapter name. This uses D3D12 for OpenGL and disables
Vulkan. Confirm the guest renderer with
`.gradle/android-test/sdk/platform-tools/adb -s emulator-5586 shell dumpsys SurfaceFlinger | grep 'GLES:'`.
Keep the backend constant within each before/after comparison.

In a second terminal, wait for Android to start. **Provision clears Mindustry
data on the dedicated TMS34 emulator (port 5586)**, disables networking there,
and installs the app, mod, test probes, 13 synthetic schematics and a ZIP.
Provision again before each clean run. Wait for the English game menu before
starting the test. The harness briefly runs adbd as root on the userdebug
image to provision fixtures and hash owner-only files. The game runs under its
regular application UID.

```sh
scripts/android/avd.sh provision
scripts/android/avd.sh test
scripts/android/avd.sh stop
```

The test uses adb touch events and an Android instrumentation APK for pinch.
A separate observer mod reads Arc positions and state on request. Neither test
component ships in the release JAR. PNGs, matching scene TSVs and the last
observed scene are under `results/`. The test performs real batch and merge
writes and checks every restored MSCH path and digest. The last assertion
compares the original portrait search width with the width after rotating
inside details. Use the pinned default screen size and leave Android animations
disabled as configured by provision.

## Optional four-core CPU comparison on WSL2

Use `scripts/android/avd.sh benchmark-library /absolute/path/to/fixtures` to
provision with a large MSCH-only directory instead of the 13 test files. This
also clears the emulator game profile. Use a copy with enough rows to scroll
past the first page. Wait for the landscape menu (1920 by 1080), with library
scroll at the top. Run on an idle host. Use the PID of the
headless TMS34 QEMU process. The setup checks its command, cgroup and four
KVM threads before changing anything. Only run the privileged helper from
a trusted checkout.

```bash
pid=...  # TMS34 QEMU process
quota() {
    wsl.exe -d "$WSL_DISTRO_NAME" -u root --cd "$PWD" --exec /usr/bin/python3 -I scripts/android/quota.py "$pid" "$1"
}
(
    quota setup || exit 1
    trap 'quota restore' EXIT
    python3 -B scripts/android/performance.py /sys/fs/cgroup/tms-android-"$pid"/vcpu{0,1,2,3}
)
```

The runner warms up once and alternates the order of five pairs. Each virtual
CPU gets either unlimited time or 1.75 ms per 5 ms. Host rendering threads
remain unrestricted. `results/performance.tsv` records time from the Arc touch
release to the first UI draw ending with card zero mounted, host idle time, swapped-out pages, throttle counts,
and SurfaceFlinger presentation intervals during three swipes. This measures
a warm open, excluding input delivery and full thumbnail completion.
CPU quotas simulate scheduling pressure. The renderer, host contention and
the x86 guest limit comparisons with physical ARM phones. If interrupted,
use `quota restore` before stopping the emulator.
