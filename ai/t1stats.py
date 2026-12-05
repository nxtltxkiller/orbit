# What: reads the Reader's frame labels (<video>.labels.npz, 20 frames a second) of Tier 1 / HT1 sword footage and
#   measures how those players fight, in the sword brain's own terms (agent Tune.java): how many swings come from the
#   air (crits), jump resets after being hit, S-taps and W-taps after a swing, strafe switching, hops.
#   python ai/t1stats.py <ai dir> [name filter regex]   -> prints per video + the average, writes <ai dir>/t1-targets.json
# Why: videos can't train the sword brain (rules + numbers), but the numbers can come from how Tier 1s actually play.
import sys, os, re, glob, json
import numpy as np

d = sys.argv[1]
flt = re.compile(sys.argv[2] if len(sys.argv) > 2 else
                 r'(HT1|High_Tier_1|Tier_1|Marlow|Kylaz|ADVANCED.*[Ss]word|Sword_PvP_Techniques|Advanced_sword|SWORD_GUIDE)', re.I)
skip = re.compile(r'(Crystal|Cart|Mace|Pot|Nethpot|SMP|UHC|Spear|Axe|Montage_Cart)', re.I)

def stats(f):
    z = np.load(f)
    fb, st, jp, sw, gr, hit = (z[k].astype(np.float32) for k in ('fb', 'strafe', 'jump', 'swing', 'ground', 'hit'))
    swing = sw[:, 1] > 0.5
    got = hit[:, 1] > 0.5
    ground = gr[:, 1] > 0.5
    jump = jp[:, 1] > 0.5
    fbm = fb.argmax(1)       # 0 none, 1 W, 2 S
    stm = st.argmax(1)       # 0 none, 1 A, 2 D
    n = len(swing)
    # fighting frames: within 2 s of a swing or a hit taken
    near = np.zeros(n, bool)
    for idx in np.flatnonzero(swing | got):
        near[max(0, idx - 40): idx + 40] = True
    fight = near.sum()
    if fight < 400: return None
    sw_i = np.flatnonzero(swing)
    sw_i = sw_i[np.r_[True, np.diff(sw_i) > 3]]          # one swing per click
    air = np.mean(~ground[sw_i]) if len(sw_i) else 0
    stap = np.mean([np.any(fbm[i + 1:i + 5] == 2) for i in sw_i if i + 5 < n]) if len(sw_i) else 0
    wtap = np.mean([np.any(fbm[i + 1:i + 5] == 0) and not np.any(fbm[i + 1:i + 5] == 2) for i in sw_i if i + 5 < n]) if len(sw_i) else 0
    hits = np.flatnonzero(got); hits = hits[np.r_[True, np.diff(hits) > 5]] if len(hits) else hits
    jr_ok = [np.any(jump[i:i + 3]) for i in hits if i + 3 < n and ground[max(0, i - 1)]]
    jr = np.mean(jr_ok) if jr_ok else 0
    sw_switch = np.sum((stm[1:] != stm[:-1]) & near[1:] & (stm[1:] != 0)) / (fight / 20)
    back = np.mean(fbm[near] == 2)
    hops = np.sum(jump[1:] & ~jump[:-1] & near[1:]) / (fight / 20)
    gap = np.median(np.diff(sw_i)) if len(sw_i) > 2 else 0
    return dict(swings_s=len(sw_i) / (fight / 20), air_swing=air, stap=stap, wtap=wtap, jr=jr, strafe_switch_s=sw_switch,
                back=back, jumps_s=hops, swing_gap=gap, fight_min=fight / 1200)

rows = []
for f in sorted(glob.glob(os.path.join(d, 'videos', '*.labels.npz'))):
    name = os.path.basename(f)
    if not flt.search(name) or skip.search(name): continue
    s = stats(f)
    if not s: continue
    rows.append((name, s))
    print(f"{name[:58]:58} " + " ".join(f"{k}={v:.2f}" for k, v in s.items()))
if not rows: sys.exit('no Tier 1 sword videos labelled')
w = np.array([s['fight_min'] for _, s in rows])
avg = {k: float(np.average([s[k] for _, s in rows], weights=w)) for k in rows[0][1]}
print('\nWEIGHTED AVERAGE over', len(rows), 'videos,', round(w.sum(), 1), 'fight minutes:')
print(' '.join(f"{k}={v:.3f}" for k, v in avg.items()))
# the sword brain's numbers that follow from it (percentages); the tuner tries these as a candidate
tgt = dict(crit=round(min(100, avg['air_swing'] * 100 * 1.15)), jr=round(min(100, avg['jr'] * 100)), stap=round(avg['stap'] * 100),
           wtap=round(avg['wtap'] * 100), strafeSmart=70, hop=round(min(30, max(0, (avg['jumps_s'] - avg['swings_s'] * avg['air_swing']) * 10))))
json.dump({'average': avg, 'targets': tgt, 'videos': [n for n, _ in rows]}, open(os.path.join(d, 't1-targets.json'), 'w'), indent=1)
print('targets:', tgt)
