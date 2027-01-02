"""Compare FC Android pace logs by effective match cap after warmup.

Usage: python3 dm/tools/fc_pace.py [--warmup 30] first.log second.log
The below-25 percentage counts pace intervals. Panel counts are sampled
on-screen frame durations on measured 120 Hz displays. Use one run per file.
"""
import argparse
from collections import defaultdict
from pathlib import Path
import re
from statistics import median

PACE = re.compile(r'pace up to frame (\d+) \(([\d.]+) s\).*?; ([\d.]+) fps; GPU busy p50/p90 ([\d.]+)/')
FLOOR = re.compile(r'GPU clock floor KGSL (\d+) %')
COST = re.compile(r'pace cost up to frame (\d+).*?texture prepare ([\d.]+)')
WAIT = re.compile(r'waited for a core ([\d.]+)')


PANEL = re.compile(r'panel up to frame (\d+): refresh [\d.]+ ms \(([\d.]+) Hz, measured\);'
                   r'.*?refreshes: (\d+) / (\d+) / (\d+) / (\d+) frames, no timing (\d+), discarded (\d+)')


def analyze(lines, warmup):
    elapsed = 0
    group = None
    samples = defaultdict(list)
    meta = {'scale': '?', 'upscaler': '?', 'trials': 0}
    charging = set()
    temperatures = []
    frame = stable_from = None
    sample = None
    for line in lines:
        if 'env DM_RES_SCALE=' in line:
            meta['scale'] = line.split('DM_RES_SCALE=')[1].split()[0]
        if 'settings:' in line and 'Upscaler ' in line:
            meta['upscaler'] = line.split('Upscaler ')[1].split()[0]
        if '[fc-present] linear_trial=1' in line:
            meta['trials'] += 1
        if '[fc-mode]' in line or '[fc-temp]' in line:
            fields = dict(re.findall(r'(\w+)=(\S+)', line))
            if 'charging' in fields:
                charging.add(fields['charging'])
            battery = fields.get('battery', '').rstrip('C')
            if re.fullmatch(r'\d+(\.\d+)?', battery):
                temperatures.append(float(battery))
            if '[fc-mode]' in line:
                target = fields.get('target') if fields.get('scene') == 'play' else None
                if group != target:
                    stable_from = sample = None
                group = target
            continue
        if 'pace up to frame' in line:
            sample = None
            m = PACE.search(line)
            if m:
                frame = m[1]
                elapsed += float(m[2])
                if elapsed >= warmup * 60 and group in ('40', '45', '60', '30'):
                    sample = {'fps': float(m[3]), 'gpu': float(m[4])}
                    floor = FLOOR.search(line)
                    if floor:
                        sample['floor'] = int(floor[1])
                    if group == '60':
                        sample['near60'] = sample['fps'] >= 58
                    sample['miss'] = sample['fps'] < int(group) * .9
                    samples[group].append(sample)
                    if stable_from is None:
                        stable_from = int(frame)
        elif sample is not None and 'panel up to frame' in line:
            panel = PANEL.search(line)
            if panel and 118 <= float(panel[2]) <= 122:
                counts = tuple(map(int, panel.groups()[2:]))
                # Each report samples the latest window of frames, delayed
                # by eight presents. Exclude windows spanning a scene switch.
                if int(panel[1]) - sum(counts) - 8 >= stable_from:
                    sample['panel'] = counts[:4]
        elif sample is not None and 'pace cost up to frame' in line:
            m = COST.search(line)
            if m and m[1] == frame:
                sample['prep'] = float(m[2])
                wait = WAIT.search(line)
                if wait:
                    sample['wait'] = float(wait[1])
        elif sample is not None and '[texture-cost]' in line:
            fields = dict(re.findall(r'(\w+)=([-\d.]+)', line))
            if fields.get('frame') == frame:
                for key in ('lock_ms', 'registry_upload_ms', 'gpu_writes_ms', 'tracked_ms'):
                    if key in fields:
                        sample[key] = float(fields[key])
    meta['minutes'] = round(elapsed / 60, 1)
    meta['charging'] = '/'.join(sorted(charging)) or '?'
    if temperatures:
        meta.update(start_C=temperatures[0], peak_C=max(temperatures))
    return meta, samples


def describe(rows):
    slow = sum(r['fps'] < 25 for r in rows)
    out = [f'{len(rows)} samples', f'below 25 fps {slow} ({100 * slow / len(rows):.2f}%)']
    for key in ('fps', 'gpu', 'prep', 'wait', 'lock_ms', 'registry_upload_ms', 'gpu_writes_ms', 'tracked_ms'):
        values = [r[key] for r in rows if key in r and r[key] >= 0]
        if values:
            out.append(f'{key}={median(values):.3f}')
    floors = [r['floor'] for r in rows if 'floor' in r]
    if floors:
        out.append(f'KGSL 100% requests={floors.count(100)}/{len(floors)}')
    misses = [r['miss'] for r in rows if 'miss' in r]
    if misses:
        out.append(f'below 90% of cap={sum(misses)}/{len(misses)}')
    fast = [r['near60'] for r in rows if 'near60' in r]
    if fast:
        out.append(f'at least 58 fps={sum(fast)}/{len(fast)} ({100 * sum(fast) / len(fast):.1f}%)')
    panel = [r['panel'] for r in rows if 'panel' in r]
    if panel:
        counts = [sum(column) for column in zip(*panel)]
        out.append('120 Hz panel frames at 1/2/3/4+ refreshes=' + '/'.join(map(str, counts)))
    return ', '.join(out)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--warmup', type=float, default=30, help='skip this many initial minutes')
    parser.add_argument('logs', nargs='+', type=Path)
    args = parser.parse_args()
    for path in args.logs:
        with path.open(encoding='utf-8', errors='replace') as stream:
            info, data = analyze(stream, args.warmup)
        print(path.name, ' '.join(f'{k}={v}' for k, v in info.items()))
        if not data:
            print('  No matching gameplay samples after warmup.')
        for cap, rows in sorted(data.items()):
            print(f'  {cap} fps cap, medians in fps and ms, {describe(rows)}')
