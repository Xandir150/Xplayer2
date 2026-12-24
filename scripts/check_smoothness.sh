#!/usr/bin/env bash
# Is the film smooth on the glasses? A release check on a real phone, see BUILDING.md.
#
#   scripts/check_smoothness.sh film [seconds] [package]    a film plays in the glasses
#   scripts/check_smoothness.sh pc [seconds] [package]      a PC desktop with something moving on it
#
# Start the picture first. Nothing on the phone is changed. Exit code 0: passed.
set -euo pipefail

mode=${1:-film}; seconds=${2:-20}; package=${3:-com.teleteh.xplayer2}
case $mode in film|pc) ;; *) sed -n '2,8p' "$0"; exit 2 ;; esac

counts() {
    adb shell dumpsys activity "$package/com.teleteh.xplayer2.player.PlayerActivity" |
        tr -d '\r' | sed -n 's/.*frames released=\([0-9]*\) drawn=\([0-9]*\) late=\([0-9]*\) uneven=\([0-9]*\).*/\1 \2 \3 \4/p' | tail -1
}

pc_steps() {
    adb shell dumpsys activity "$package/com.teleteh.xplayer2.player.PlayerActivity" |
        tr -d '\r' | grep -E '^ *pc (arrived|decoded|shown)=' || true
}

before=$(counts)
[ -n "$before" ] || { echo "No player of $package is open."; exit 2; }
pc_before=$(pc_steps)
# The length of a refresh, in nanoseconds: the steps of a film are whole numbers of them.
refresh=$(adb shell dumpsys SurfaceFlinger --latency | head -1 | tr -d '\r')
adb shell "dumpsys SurfaceFlinger --timestats -disable -clear -enable" >/dev/null
sleep "$seconds"
stats=$(adb shell "dumpsys SurfaceFlinger --timestats -dump" | tr -d '\r')
adb shell "dumpsys SurfaceFlinger --timestats -disable" >/dev/null
after=$(counts)
pc_after=$(pc_steps)
[ -n "$after" ] || { echo "The player closed during the check."; exit 2; }

REFRESH=$refresh STATS=$stats PC_BEFORE=$pc_before PC_AFTER=$pc_after python3 - "$mode" "$seconds" $before $after <<'P'
import datetime, os, re, sys
mode, seconds = sys.argv[1], float(sys.argv[2])
b, a = [int(x) for x in sys.argv[3:7]], [int(x) for x in sys.argv[7:11]]
released, drawn, late, uneven = (y - x for x, y in zip(b, a))

# The busiest SurfaceView is the picture. The system may list it once for each refresh rate.
layers = {}
for block in os.environ['STATS'].split('layerName = ')[1:]:
    name = block.split('\n', 1)[0]
    # "SurfaceView[name]" from Android 12, "SurfaceView - name" before it.
    if 'SurfaceView' not in name: continue
    layer = layers.setdefault(name, [0, 0, {}])
    layer[0] += int(re.search(r'totalFrames = (\d+)', block)[1])
    layer[1] += int(re.search(r'droppedFrames = (\d+)', block)[1])
    gaps = re.search(r'present2present histogram[^\n]*\n([^\n]*)', block)
    for ms, n in re.findall(r'(\d+)ms=(\d+)', gaps[1]) if gaps else []:
        if int(n): layer[2][int(ms)] = layer[2].get(int(ms), 0) + int(n)
total, dropped, hist = max(layers.values(), default=(0, 0, {}), key=lambda x: x[0])
if not hist: sys.exit('No moving picture was found.')
print(f'display: {total / seconds:.1f} pictures a second, {dropped} dropped, gaps in ms: {hist}')

def pc(text):
    found = re.findall(r'pc (\w+)=(\d+) from=(\d+) now=(\d+) steps=(\S+) long=(\S*)', text)
    return {n: (int(c), int(f), int(t), [int(x) for x in s.split('/')], [x for x in l.split(',') if x]) for n, c, f, t, s, l in found}
old, new = pc(os.environ['PC_BEFORE']), pc(os.environ['PC_AFTER'])
if mode == 'pc' and old.keys() - new.keys(): sys.exit('The PC picture ended during the check. Repeat it.')
if mode == 'pc' and new:
    print('pictures a second and their steps in ms: under 8, 8-24, 25-41, 42-74, 75 and more')
for name, (count, began, now, steps, long) in new.items() if mode == 'pc' else ():
    c, f, t, s, l = old.get(name, (0, 0, 0, [], []))
    if not c or f != began: sys.exit(f'The PC picture began anew during the check ({name}). Repeat it.')
    print(f'{name:8} {(count - c) * 1000 / max(now - t, 1):5.1f}  ' + ' '.join(str(x - y) for x, y in zip(steps, s)))
    for one in [x for x in long if x not in l]:
        ms, at = one.split('@')
        print(f"         {ms} ms until {datetime.datetime.fromtimestamp(int(at) / 1000).strftime('%H:%M:%S.%f')[:-3]}")

ok = True
def check(name, share, limit):
    global ok
    good = share <= limit
    ok &= good
    print(f"{'ok  ' if good else 'FAIL'} {name}: {share:.1%} (limit {limit:.0%})")

check('dropped by the display', dropped / max(total + dropped, 1), 0.01)
if mode == 'film':
    if released < seconds * 10: sys.exit('The film does not play.')
    print(f'film: {released} frames released, {drawn} drawn, {late} late')
    check('lost before drawing', max(released - drawn, 0) / released, 0.02)
    check('drawn too late', late / released, 0.03)
    step = 1000 * seconds / released
    if total > released * 2 or uneven:  # redrawn with the head: only the app knows the film's steps
        check('uneven steps', uneven / released, 0.05)
    elif total > released * 1.2:
        print('--   uneven steps: not known, 2D→3D redraws the picture between the film\'s frames')
    else:
        # A step is the whole number of refreshes below or above the film's own: 33 and 44 ms for
        # 24 fps at 90 Hz, 33 and 50 at 60 Hz, 42 alone at 72 Hz. The display reports a length as
        # the next of its own marks, two or four ms apart, hence the 2 ms either way.
        refresh = int(os.environ.get('REFRESH') or 0) / 1e6
        if not 4 <= refresh <= 42: sys.exit('The length of a refresh is not known.')
        whole = step / refresh
        lengths = {round(whole)} if abs(whole - round(whole)) < 0.05 else {int(whole), int(whole) + 1}
        even = {g for g in hist if any(abs(g - n * refresh) <= 2 for n in lengths)}
        check('uneven steps', 1 - sum(hist[g] for g in even) / sum(hist.values()), 0.02)
sys.exit(0 if ok else 1)
P
