"""WSL2 only. Temporarily delegate four CPU limits for this one running test emulator."""
from pathlib import Path
import os
import sys

root = Path('/sys/fs/cgroup')
pid = int(sys.argv[1])
proc = Path('/proc') / str(pid)
base = root / f'tms-android-{pid}'
groups = [base / f'vcpu{i}' for i in range(4)]


def put(file, value):
    file.write_text(f'{value}\n')


def restore():
    if not base.exists():
        return
    if str(pid) in (base / 'cgroup.procs').read_text().split():
        put(root / 'init.scope/cgroup.procs', pid)
    for group in groups:
        if group.exists():
            group.rmdir()
    base.rmdir()


def setup():
    cmd = (proc / 'cmdline').read_bytes().split(b'\0')
    if (proc/'exe').resolve().name != 'qemu-system-x86_64-headless' or cmd[1:5] != [b'-avd', b'TMS34', b'-port', b'5586']:
        raise SystemExit('Not the TMS34 emulator')
    if (proc / 'cgroup').read_text().strip() != '0::/init.scope':
        raise SystemExit('Expected a dedicated emulator started directly by WSL')
    # Field 43 in proc_pid_stat counts CPU time spent running a virtual CPU.
    tids = sorted(int(f.parent.name) for f in (proc/'task').glob('*/stat')
                  if int(f.read_text().rsplit(')',1)[1].split()[40]) > 0)
    if len(tids) != 4:
        raise SystemExit(f'Expected four active KVM threads, found {tids}')
    owner = proc.stat().st_uid
    base.mkdir()
    try:
        put(base/'cgroup.procs',pid)
        for g,tid in zip(groups,tids):
            g.mkdir()
            put(g/'cgroup.type','threaded')
            if g == groups[0]:
                put(base/'cgroup.subtree_control','+cpu')
            put(g/'cgroup.threads',tid)
            os.chown(g/'cpu.max',owner,-1)
            print(tid, g)
    except BaseException:
        restore()
        raise


if sys.argv[2] == 'setup':
    setup()
elif sys.argv[2] == 'restore':
    restore()
