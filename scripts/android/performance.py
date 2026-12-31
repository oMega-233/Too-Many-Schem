"""Sample library opening and presented game frames. Run against the dedicated test AVD only."""
from pathlib import Path
from statistics import median
import math
import sys
import time
from test import Screen, OUT, shell, adb


def wait_for(screen, ready):
    # Transitions and thumbnail work can span many input frames under quota.
    deadline = time.monotonic() + 12
    while not ready():
        if time.monotonic() >= deadline:
            raise AssertionError(f'Unexpected screen: {screen.title}')
        time.sleep(.25)
        screen.read()


def sample(screen):
    assert screen.title == 'Menu'
    screen.tap('Schematics')
    wait_for(screen, lambda: screen.matches('Find duplicates'))
    previous = screen.get('open-ns').text
    screen.tap('Schematics', 1.3)
    wait_for(screen, lambda: screen.get('open-ns').text != previous and screen.matches('schematic-card-0'))
    assert screen.title == 'SchematicsDialog'
    opened = int(screen.get('open-ns').text)/1e6
    assert 0 < opened < 15000
    count = screen.count()
    first = 'schematic-card-0'
    assert screen.matches(first), 'Reset the scroll position before benchmarking'
    layer = shell('dumpsys SurfaceFlinger --list | grep "^SurfaceView.*anuke.*BLAST"')
    assert layer and '\n' not in layer
    # Keep the three swipes below SurfaceFlinger's 127-frame history at 60 Hz.
    data = shell('dumpsys SurfaceFlinger --latency-clear; date +%s%N; '
                 'for i in 1 2 3; do input touchscreen swipe 665 876 665 318 620; done; '
                 'sleep .04; date +%s%N; dumpsys SurfaceFlinger --latency "' + layer + '"')
    start, end, *rows = data.splitlines()
    seconds = (int(end) - int(start)) / 1e9
    assert seconds > 0
    actual = [int(row.split()[1]) for row in rows if len(row.split()) == 3]
    actual = [x for x in actual if 0 < x < 2**63-1]
    # A stalled game may present only a few frames. Keep slow samples in the result.
    assert 0 < len(actual) < 127, len(actual)
    intervals = [(b-a)/1e6 for a, b in zip(actual, actual[1:])]
    assert all(ms >= 0 for ms in intervals)
    screen.read()
    assert screen.title == 'SchematicsDialog' and not screen.matches(first)
    # The library restores its last scroll position, even across dialog dismissals.
    for _ in range(4):
        screen.act('input swipe 665 320 665 955 70', .7)
        if screen.matches(first):
            break
    assert screen.matches(first)
    screen.tap('Back', .65)
    wait_for(screen, lambda: screen.title == 'Menu')
    return count, opened, intervals, seconds


def p95(data):
    if not data:
        return math.nan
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
    count, opened, intervals, _ = sample(s)
    print('Warmup',count,round(opened,1),len(intervals),flush=True)
    if not groups:
        return
    assert len(groups) == 4
    results = {'max': [], '1750': []}
    with (OUT/'performance.tsv').open('w') as out:
        print('cpu_us_per_5000\tschematics\topen_ms\tscroll_seconds\tpresentations\thost_idle_pct\tswap_out_pages\tthrottles_per_core\tframe_intervals_ms', file=out)
        try:
            for pair in range(5):
                for limit in (list(results) if pair % 2 == 0 else list(reversed(results))):
                    quota(groups,limit)
                    time.sleep(.55)
                    start = [throttled(g) for g in groups]
                    total, idle, swap = host_load()
                    n, opened, frames, seconds = sample(s)
                    end_total, end_idle, end_swap = host_load()
                    idle_pct = round(100 * (end_idle - idle) / (end_total - total), 1)
                    assert n == count
                    diff = [throttled(g)-v for g,v in zip(groups,start)]
                    assert (min(diff) > 0 if limit != 'max' else max(diff) == 0), diff
                    results[limit].append((opened,frames,seconds))
                    print(limit,n,round(opened,2),round(seconds,4),len(frames)+1,idle_pct,end_swap-swap,','.join(map(str,diff)),','.join(f'{v:.3f}' for v in frames),
                          sep='\t', file=out, flush=True)
                    print(pair,limit,round(opened,2),len(frames)+1,round(p95(frames),1),diff,'idle%',idle_pct,'swap',end_swap-swap,flush=True)
        finally:
            quota(groups,'max')
    for limit, runs in results.items():
        frames = [v for _, seq, _ in runs for v in seq]
        print(limit,'median open',round(median(a for a,_,_ in runs),1),'frames',len(frames)+len(runs),
              'fps',round((len(frames)+len(runs))/sum(t for _,_,t in runs),1),'p95',round(p95(frames),1),
              'over 100ms',sum(v>100 for v in frames))


if __name__ == '__main__':
    run([Path(g) for g in sys.argv[1:]])
