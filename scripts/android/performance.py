"""Sample library opening and presented game frames. Run against the dedicated test AVD only."""
from pathlib import Path
from statistics import median
import math
import sys
import time
from test import Screen, OUT, shell, adb


def sample(screen):
    assert screen.title == 'Menu'
    screen.tap('Schematics')
    previous = screen.get('open-ns').text
    screen.tap('Schematics', 1.3)
    assert screen.get('open-ns').text != previous, 'Stale open timing'
    assert screen.title == 'SchematicsDialog'
    opened = int(screen.get('open-ns').text)/1e6
    assert 0 < opened < 15000
    count = screen.count()
    first = 'schematic-card-0'
    assert screen.matches(first), 'Reset the scroll position before benchmarking'
    layer = shell('dumpsys SurfaceFlinger --list | grep "^SurfaceView.*anuke.*BLAST"')
    assert layer and '\n' not in layer
    data = shell('dumpsys SurfaceFlinger --latency-clear; '
                 'for i in 1 2 3; do input touchscreen swipe 665 876 665 318 620; done; '
                 'sleep .16; dumpsys SurfaceFlinger --latency "' + layer + '"')
    actual = [int(row.split()[1]) for row in data.splitlines() if len(row.split()) == 3]
    actual = [x for x in actual if 0 < x < 2**63-1]
    assert 5 < len(actual) < 127, len(actual)
    intervals = [(b-a)/1e6 for a, b in zip(actual, actual[1:])]
    assert min(intervals) >= 0
    screen.read()
    assert screen.title == 'SchematicsDialog' and not screen.matches(first)
    # The library restores its last scroll position, even across dialog dismissals.
    for _ in range(4):
        screen.act('input swipe 665 320 665 955 70', .7)
        if screen.matches(first):
            break
    assert screen.matches(first)
    screen.tap('Back', .65)
    return count, opened, intervals


def p95(data):
    return sorted(data)[math.ceil(.95*len(data))-1]


def quota(groups, limit):
    for group in groups:
        (group/'cpu.max').write_text(f'{limit} 5000\n')
        assert (group/'cpu.max').read_text().split()[0] == str(limit)


def throttled(group):
    stats = dict(line.split() for line in (group/'cpu.stat').read_text().splitlines())
    return int(stats['nr_throttled'])


def host_load():
    # Keep interference visible in the raw data. Guest time is already in user time.
    times = list(map(int, Path('/proc/stat').read_text().splitlines()[0].split()[1:9]))
    vm = dict(line.split() for line in Path('/proc/vmstat').read_text().splitlines())
    return sum(times), times[3], int(vm['pswpout'])


def run(groups):
    assert adb('emu','avd','name').splitlines()[0] == 'TMS34'
    assert shell('cat /sys/devices/system/cpu/online') == '0-3'
    s = Screen()
    assert s.w >= 1600 and s.h == 1080
    count, opened, intervals = sample(s)
    print('Warmup',count,round(opened,1),len(intervals),flush=True)
    if not groups:
        return
    assert len(groups) == 4
    results = {'max': [], '1750': []}
    with (OUT/'performance.tsv').open('w') as out:
        print('cpu_us_per_5000\tschematics\topen_ms\thost_idle_pct\tswap_out_pages\tthrottles_per_core\tframe_intervals_ms', file=out)
        try:
            for pair in range(5):
                for limit in (list(results) if pair % 2 == 0 else list(reversed(results))):
                    quota(groups,limit)
                    time.sleep(.55)
                    start = [throttled(g) for g in groups]
                    total, idle, swap = host_load()
                    n, opened, frames = sample(s)
                    end_total, end_idle, end_swap = host_load()
                    idle_pct = round(100 * (end_idle - idle) / (end_total - total), 1)
                    assert n == count
                    diff = [throttled(g)-v for g,v in zip(groups,start)]
                    assert (min(diff) > 0 if limit != 'max' else max(diff) == 0), diff
                    results[limit].append((opened,frames))
                    print(limit,n,round(opened,2),idle_pct,end_swap-swap,','.join(map(str,diff)),','.join(f'{v:.3f}' for v in frames),
                          sep='\t', file=out, flush=True)
                    print(pair,limit,round(opened,2),len(frames),round(p95(frames),1),diff,'idle%',idle_pct,'swap',end_swap-swap,flush=True)
        finally:
            quota(groups,'max')
    for limit, runs in results.items():
        frames = [v for _, seq in runs for v in seq]
        print(limit,'median open',round(median(a for a,_ in runs),1),'frames',len(frames),
              'fps',round(len(frames)*1000/sum(frames),1),'p95',round(p95(frames),1),
              'over 100ms',sum(v>100 for v in frames))


if __name__ == '__main__':
    run([Path(g) for g in sys.argv[1:]])
