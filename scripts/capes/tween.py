"""tween.py <scene> <frames>: fills in every second frame by following how things moved (optical flow), so half the frames need rendering."""
import cv2, numpy as np, sys, os
from paint import R
name, n = sys.argv[1], int(sys.argv[2]); P = lambda f: f'{R}/{name}/{f % n:02d}_c.png'; dis = cv2.DISOpticalFlow_create(cv2.DISOPTICAL_FLOW_PRESET_MEDIUM); rd = lambda f: cv2.imread(P(f), cv2.IMREAD_UNCHANGED).astype(np.float32); since = float(os.environ.get('SINCE', 9e18))
def grey(a): c = a[..., :3].mean(-1) * a[..., 3] / 65535; return np.clip((c / 65535) ** .5 * 200 + a[..., 3] / 65535 * 55, 0, 255).astype(np.uint8)
for f in range(1, n, 2):
    if os.path.exists(P(f)) and os.path.getmtime(P(f)) > since: continue
    a, b = rd(f - 1), rd(f + 1); a[..., :3] *= a[..., 3:] / 65535; b[..., :3] *= b[..., 3:] / 65535; ga, gb = grey(rd(f - 1)), grey(rd(f + 1)); u, v = dis.calc(ga, gb, None), dis.calc(gb, ga, None); h, w = ga.shape; y, x = np.mgrid[0:h, 0:w].astype(np.float32); A = cv2.remap(a, x - u[..., 0] / 2, y - u[..., 1] / 2, cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE); B = cv2.remap(b, x - v[..., 0] / 2, y - v[..., 1] / 2, cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE); m = (A + B) / 2; m[..., :3] /= np.maximum(m[..., 3:] / 65535, 1e-3); cv2.imwrite(P(f), np.clip(m, 0, 65535).astype(np.uint16))
print('tweened', name)
