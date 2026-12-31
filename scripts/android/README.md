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

## Timing individual actions

Read a scene before the action to attach the search observer. Each subsequent
scene contains a `Clock` row named `operation`. Its final field contains
`origin start first ready longest frames over33 over100`, separated by spaces.
The clock starts on Arc touch release (`up`) or a search text change (`change`).
Times are nanoseconds. Only `start` is absolute on the device's monotonic clock.
`first` ends at the next UI draw end. It excludes input delivery and display
presentation. `ready` follows the comparison result, settled search counter,
batch configuration or preview. Verify the expected dialog before using it.
Zero means no matching draw was observed.

`longest` includes the initial delay and subsequent draw intervals until the
scene request. The counters track intervals over 33.33 and 100 ms. The interval
across a probe dump is excluded. Leave the game untouched between actions.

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

## Optional physical-device CPU affinity check

`scripts/android/build-affinity.sh` builds a test-only companion at
`.gradle/android-test/affinity.jar` using the SDK and API above. It does not
connect to a device. Never run the AVD provisioning commands on a physical device.

Use a dedicated test game. Check the processor entries in `/proc/cpuinfo`
first. The fixed mask `f` assumes CPUs 0–3 are the four Cortex-A720 cores
(part 0xd81), as on the SM-X920. Install the companion in the test game's
mods directory, restart the game and keep it in the foreground. Create
`tms-a720.request` in the game data directory to restrict the game's own
threads. Allow the one-time taskset calls to finish before timing.

Check the TmsAffinity log and verify `Cpus_allowed_list` in every
`/proc/<pid>/task/<tid>/status` before and after scrolling. Sample the GL
thread's last CPU (field 39 of its stat file) during a swipe. Backgrounding
the game can itself restrict its CPUs. Compare in the foreground with the
same refresh rate. This does not cap frequencies or change GPU settings.

Stop the test game, remove the companion and any pending request, and restart
to restore normal scheduling. Confirm the foreground thread masks again.
