// Grab and throw the Play page's player (port of web scene.js fling(), then more). While held it is a point mass on
// a rod under the cursor (the hand trails ~70 ms, so it feels heavy); let go and it is a free body in a world with
// depth: thrown upward it sails back into the scene, smaller with distance. Where it lands is read off the menu
// panorama under its feet: water swallows it to the waist with a splash, ripples and a bob; sand, snow or grass
// kick up a puff in the ground's own colour, with a squash and a small bounce. Then it gets up and walks home.
// Costs nothing until thrown; Reduce motion turns it off.
use crate::App;
use eframe::egui::{self, Color32, Mesh, Pos2, Rect, Sense, Stroke, Vec2, pos2, vec2};

#[derive(Clone, Copy, PartialEq, Default, Debug)]
pub(super) enum Ground { #[default] Dirt, Sand, Snow, Water }

/// A speck of water or dust, in the throw's world (x right, y down with 0 = ground, z away), px and px/s.
struct Bit { p: [f32; 3], v: [f32; 3], age: f32, life: f32, r: f32, col: Color32, drop: bool }
/// A ripple on the water at (x, z).
struct Ring { x: f32, z: f32, age: f32, life: f32, r0: f32, speed: f32 }

#[derive(Default)]
pub(super) struct Fling {
    // the body: Verlet positions (px from its spot, per 4 ms step), roll angle th and its speed om
    x: f32, y: f32, z: f32, px: f32, py: f32, pz: f32, th: f32, om: f32,
    drag: bool, mx: f32, my: f32, gx: f32, gy: f32, rod: f32, a0: f32, vx: f32, vy: f32,
    ground_t: f32, flew: bool, live: bool, last: f64,
    yaw: f32,          // turn added to the pose (walks home facing where it goes)
    walk: f32,         // stride phase while walking home
    sq: f32, sq_v: f32, // squash spring (+ squashed, - stretched)
    sink: f32, sink_v: f32, wet_t: f32, wet: bool, // waist-deep in water: depth (x H), bob, time in
    ground: Ground, dust: Color32,
    bits: Vec<Bit>, rings: Vec<Ring>, ring_at: f32,
    test: Option<(f64, Option<f64>)>, // ORBIT_FLING: throw time, freeze after (s)
    tested: bool,
    landed_at: f64,
}

/// What the pose needs from the throw this frame.
pub(super) struct View { pub yaw: f32, pub limbs: Option<[(f32, f32); 4]>, pub tag: Vec2, pub tag_scale: f32 }

/// An angle into -PI..PI (no loops: NaN/inf come back as 0).
fn wrap(a: f32) -> f32 { if !a.is_finite() { return 0.0; } (a + std::f32::consts::PI).rem_euclid(std::f32::consts::TAU) - std::f32::consts::PI }
/// Perspective for depth z: (scale, lift of the ground point toward the horizon).
fn proj(h: f32, z: f32) -> (f32, f32) { let (d, hz) = (h * 2.4, h * 0.42); let s = d / (d + z.max(0.0)); (s, -hz * (1.0 - s)) }

/// Water, sand, snow or other ground, from the panorama colour under the landing point.
pub(super) fn classify(c: Color32) -> Ground {
    let (r, g, b) = (c.r() as i32, c.g() as i32, c.b() as i32);
    let (mx, mn) = (r.max(g).max(b), r.min(g).min(b));
    if mn > 185 && mx - mn < 28 { return Ground::Snow; }
    if b > r + 12 && b + 10 >= g && b > 50 { return Ground::Water; }
    if r >= g && g > b + 12 && r - b > 30 && r > 140 && g > 120 { return Ground::Sand; }
    Ground::Dirt
}

/// Input + physics + effects for this frame. `model` = the player's rect at rest. Returns how to pose it.
pub(super) fn update(app: &mut App, ui: &mut egui::Ui, model: Rect) -> View {
    let ctx = ui.ctx().clone();
    let motion = app.motion();
    let now = ctx.input(|i| i.time);
    let win = ctx.content_rect();
    let h = model.height();
    let c = model.center();
    let hf = h / 2.0;
    let st = app.state::<Fling>();

    // test hook: ORBIT_FLING=water|sand|snow|dirt throws it once, 1 s in; ORBIT_FLING_FREEZE=secs stops time that long after it lands
    if !st.tested {
        st.tested = true;
        if let Ok(kind) = std::env::var("ORBIT_FLING") {
            st.test = Some((now + 1.0, std::env::var("ORBIT_FLING_FREEZE").ok().and_then(|v| v.parse().ok())));
            st.ground = match kind.as_str() { "water" => Ground::Water, "sand" => Ground::Sand, "snow" => Ground::Snow, _ => Ground::Dirt };
        }
    }
    if let Some((at, _)) = st.test {
        if !st.live && now >= at && !st.flew { // the throw: up and a little right, back into the scene
            st.px = st.x + h * 0.0012; st.py = st.y + h * 0.0125; st.pz = st.z - h * 0.004;
            st.om = 0.9; st.live = true; st.last = now; st.flew = true;
        } else if !st.live && now < at { ctx.request_repaint_after(std::time::Duration::from_millis(50)); }
    }

    // ---- input: grab the player (not while Reduce motion is on)
    let (s0, lift0) = proj(h, st.z);
    let cur = pos2(c.x + st.x * s0, c.y + st.y * s0 + lift0);
    let hit = Rect::from_center_size(cur, vec2(h * 0.34 * s0, h * 0.92 * s0));
    let resp = ui.interact(hit, ui.scope_id().with("fling"), if motion { Sense::drag() } else { Sense::hover() });
    if motion && (resp.hovered() || st.drag) { ctx.set_cursor_icon(if st.drag { egui::CursorIcon::Grabbing } else { egui::CursorIcon::Grab }); }
    if let Some(p) = ctx.input(|i| i.pointer.latest_pos()) { st.mx = p.x; st.my = p.y; }
    if resp.drag_started() && motion {
        let down = ctx.input(|i| i.pointer.press_origin()).unwrap_or(pos2(st.mx, st.my));
        // grab it where it is on screen
        st.x *= s0; st.y = st.y * s0 + lift0; st.z = 0.0; st.px = st.x; st.py = st.y; st.pz = 0.0;
        st.sink = 0.0; st.sink_v = 0.0; st.wet = false;
        let (cx, cy) = (c.x + st.x, c.y + st.y);
        let (dx, dy) = (cx - down.x, cy - down.y);
        st.rod = dx.hypot(dy).max(8.0); st.a0 = dx.atan2(dy) - st.th;
        st.gx = down.x; st.gy = down.y; st.vx = 0.0; st.vy = 0.0;
        st.drag = true; st.live = true; st.last = now; st.flew = true;
    }
    if st.drag && !ctx.input(|i| i.pointer.primary_down()) {
        // let go: the hand's speed, capped; a throw upward or a hard flick pushes it away into the scene
        st.drag = false;
        let cap = h * 0.017;
        let (mut vx, mut vy) = (st.vx * 0.004, st.vy * 0.004);
        let v = vx.hypot(vy);
        if v > cap { vx = vx / v * cap; vy = vy / v * cap; }
        let vz = (-vy).max(0.0) * 1.6 + (v - cap * 0.5).max(0.0) * 0.6;
        st.px = st.x - vx; st.py = st.y - vy * 0.75; st.pz = st.z - vz;
        st.om += vx / h * 30.0; // a sideways throw sets it tumbling a little
    }

    if !st.live { return View { yaw: 0.0, limbs: None, tag: Vec2::ZERO, tag_scale: 1.0 }; }

    // ---- physics, in 4 ms steps
    let frozen = st.test.and_then(|(_, f)| f.map(|f| st.landed_at > 0.0 && now > st.landed_at + f)).unwrap_or(false);
    // a frame closer than 1 ms to the last one waits for the next (dividing by a tiny step spins it wildly)
    let mut dt = ((now - if st.last > 0.0 { st.last } else { now }) as f32).min(0.05);
    if !dt.is_finite() || dt < 0.001 { dt = 0.0; } else { st.last = now; }
    if st.last == 0.0 { st.last = now; }
    if frozen { dt = 0.0; st.last = now; }
    let n = ((dt / 0.004).round() as usize).max(if dt > 0.0 { 1 } else { 0 });
    let hs = if n > 0 { dt / n as f32 } else { 0.0 };
    let g = 5.2 * h;
    let far = h * 7.0;
    let k = 1.0 - (-dt / 0.07).exp();
    st.gx += (st.mx - st.gx) * k; st.gy += (st.my - st.gy) * k;
    let (x0, y0) = (st.x, st.y);
    let mut impact: Option<f32> = None;
    for _ in 0..n {
        let air = if st.drag { 0.982 } else { 0.996 };
        let mut nx = st.x + (st.x - st.px) * air;
        let mut ny = st.y + (st.y - st.py) * air + g * hs * hs;
        let mut nz = st.z + (st.z - st.pz) * air;
        if st.drag {
            nz = st.z * (-hs * 9.0).exp(); // picked up: it comes to your hand
            let (cx, cy) = (st.gx - c.x, st.gy - c.y);
            let (mut dx, mut dy) = (nx - cx, ny - cy);
            let mut d = dx.hypot(dy);
            if d < 0.001 { dx = 0.0; dy = st.rod; d = st.rod; }
            nx = cx + dx / d * st.rod; ny = cy + dy / d * st.rod;
            let t = wrap((nx - cx).atan2(ny - cy) - st.a0);
            st.om = (wrap(t - st.th) / hs).clamp(-40.0, 40.0); st.th = t;
            st.px = st.x; st.py = st.y; st.pz = st.z; st.x = nx; st.y = ny; st.z = nz;
        } else {
            st.px = st.x; st.py = st.y; st.pz = st.z; st.x = nx; st.y = ny; st.z = nz;
            st.th = wrap(st.th + st.om * hs); st.om *= (-hs * 0.5).exp();
            let s = proj(h, st.z).0;
            let lim = (win.width() / 2.0 - h * 0.2) / s; // side walls widen with distance
            let home = c.x - win.center().x;
            if st.x + home < -lim { st.px = -lim - home + (st.x - st.px) * 0.4; st.x = -lim - home; }
            if st.x + home > lim { st.px = lim - home + (st.x - st.px) * 0.4; st.x = lim - home; }
            if st.z > far { st.pz = far + (st.z - st.pz) * 0.3; st.z = far; }
            if st.z < 0.0 { st.pz = -(st.z - st.pz) * 0.3; st.z = 0.0; }
            let top = -(c.y - win.top()) / s;
            if st.y < top { st.y = top; if st.py < top { st.py = top; } }
            if st.y < -h * 0.04 { st.flew = true; }
            if st.y >= 0.0 {
                let vin = st.y - st.py;
                if st.flew && vin > h * 0.003 { impact = Some(vin); st.flew = false; }
                let water = st.wet;
                st.y = 0.0;
                st.py = if vin > h * 0.004 && !water { vin * 0.28 } else { 0.0 }; // water swallows the bounce
                let grip = if water { 0.55 } else if vin > h * 0.01 { 0.8 } else { 0.9 };
                st.px = st.x - (st.x - st.px) * grip; st.pz = st.z - (st.z - st.pz) * grip;
                if vin > h * 0.01 && !water { st.om += (st.x - st.px) / h * 40.0; } // a skid tips it over
                st.th = wrap(st.th); st.om += (-80.0 * st.th - 12.0 * st.om) * hs;
            }
        }
    }
    if st.drag && dt > 0.0 {
        let e = 1.0 - (-dt / 0.05).exp();
        st.vx += ((st.x - x0) / dt - st.vx) * e; st.vy += ((st.y - y0) / dt - st.vy) * e;
    }
    let (s, lift) = proj(h, st.z);

    // ---- landing: what is under the feet decides the effect
    if let Some(vin) = impact {
        let kk = (vin / (h * 0.017)).clamp(0.15, 1.0);
        let at = pos2(c.x + st.x * s, c.y + lift + hf * s);
        let under = app.pano_at(&ctx, at);
        let st = app.state::<Fling>();
        let forced = std::env::var("ORBIT_FLING").ok().filter(|k| k != "auto").map(|_| st.ground); // test hook; auto = read the panorama
        st.ground = forced.unwrap_or_else(|| under.map(classify).unwrap_or(Ground::Dirt));
        st.dust = under.unwrap_or(Color32::from_rgb(150, 140, 120));
        st.landed_at = now;
        land(st, h, kk);
        if st.wet { st.y = 0.0; st.py = 0.0; } // no bounce off water
    }
    let st = app.state::<Fling>();

    // ---- springs: squash, the water's sink-and-bob, walking home
    if dt > 0.0 {
        st.sq_v += (-260.0 * st.sq - 14.0 * st.sq_v) * dt; st.sq += st.sq_v * dt;
        if st.wet {
            st.wet_t += dt;
            let target = if st.wet_t < 1.7 { 0.33 + 0.015 * (st.wet_t * 5.0).sin() } else { 0.0 }; // bob, then climb out
            st.sink_v += (-38.0 * (st.sink - target) - 3.2 * st.sink_v) * dt; st.sink += st.sink_v * dt;
            st.sink = st.sink.clamp(0.0, 0.5);
            if st.wet_t > 1.7 && st.sink < 0.01 { st.wet = false; st.sink = 0.0; }
            st.ring_at -= dt;
            if st.sink > 0.05 && st.ring_at <= 0.0 { st.ring_at = 0.45; st.rings.push(Ring { x: st.x, z: st.z, age: 0.0, life: 1.4, r0: h * 0.12, speed: h * 0.16 }); }
        }
    }
    let moving = (st.x - st.px).abs() + (st.z - st.pz).abs();
    let grounded = !st.drag && st.y > -h * 0.02 && st.th.abs() < 0.08 && moving < 0.25 && (!st.wet || st.wet_t > 1.7);
    st.ground_t = if grounded { st.ground_t + dt } else { 0.0 };
    let mut walking = false;
    if st.ground_t > 0.6 && (st.x.abs() > 0.5 || st.z > 0.5) {
        // stood up: walk back to its spot, facing the way it goes, nearer = bigger
        let d = st.x.hypot(st.z);
        let v = d.min(h * 0.5 * dt);
        st.x -= st.x / d * v; st.z -= st.z / d * v; st.px = st.x; st.pz = st.z;
        st.walk += dt * 9.0;
        st.y = -(st.walk).sin().abs() * h * 0.012; st.py = st.y;
        let face = (-st.x / d).atan2(st.z / d) + 0.55; // the hero pose faces -0.55 rad
        st.yaw += (wrap(face) - st.yaw) * (1.0 - (-dt * 8.0).exp());
        walking = true;
    } else if !st.drag {
        st.yaw += (0.0 - st.yaw) * (1.0 - (-dt * 4.0).exp());
    }

    // ---- particles
    for b in &mut st.bits {
        b.age += dt;
        if b.drop {
            b.v[1] += g * 0.9 * dt;
            for i in 0..3 { b.p[i] += b.v[i] * dt; }
            if b.p[1] > 0.0 { b.age = b.life; }
        } else {
            let drag = (-dt * 3.2).exp();
            for i in 0..3 { b.v[i] *= drag; b.p[i] += b.v[i] * dt; }
            b.v[1] -= h * 0.04 * dt; // dust drifts up a touch
        }
    }
    // a droplet landing back in the water leaves a tiny ring
    let mut fall = Vec::new();
    for b in st.bits.iter().filter(|b| b.drop && b.age >= b.life && b.p[1] > 0.0 && b.r > 2.2) { fall.push((b.p[0], b.p[2])); }
    for (x, z) in fall.into_iter().take(4) { st.rings.push(Ring { x, z, age: 0.0, life: 0.7, r0: h * 0.01, speed: h * 0.07 }); }
    st.bits.retain(|b| b.age < b.life);
    for r in &mut st.rings { r.age += dt; }
    st.rings.retain(|r| r.age < r.life);

    // at rest again: stop (and stop asking for frames)
    let rest = !st.drag && st.x.abs() < 0.5 && st.z < 0.5 && st.y > -0.5 && st.th.abs() < 0.002 && st.om.abs() < 0.01 && !st.wet
        && st.sq.abs() < 0.002 && st.yaw.abs() < 0.003 && st.bits.is_empty() && st.rings.is_empty();
    if rest {
        let keep = (st.test, st.tested, st.ground);
        *st = Fling::default();
        (st.test, st.tested, st.ground) = keep;
        st.flew = st.test.is_some(); // a test throw happens once
        return View { yaw: 0.0, limbs: None, tag: Vec2::ZERO, tag_scale: 1.0 };
    }
    if !frozen { ctx.request_repaint(); }

    // limbs: flail in the air, stride walking home
    let airborne = st.drag || st.y < -h * 0.03;
    let limbs = if walking {
        let w = st.walk.sin() * 0.7;
        Some([(-w, 0.0), (w, 0.0), (w, 0.0), (-w, 0.0)])
    } else if airborne {
        let a = now as f32 * 11.0;
        Some([(a.sin() * 0.5, 0.45 + a.cos() * 0.15), (-(a + 1.3).sin() * 0.5, -0.45 - (a * 1.1).cos() * 0.15), ((a * 0.8).sin() * 0.35, 0.12), (-(a * 0.8).sin() * 0.35, -0.12)])
    } else if st.wet { Some([(-0.2, 0.5), (-0.2, -0.5), (0.0, 0.0), (0.0, 0.0)]) } // arms out on the water
    else { None };
    let sink = st.sink * h * s;
    View { yaw: st.yaw, limbs, tag: vec2(st.x * s, st.y * s + lift + sink + (1.0 - s) * hf), tag_scale: s }
}

/// The landing: splash (water) or puff (sand, snow, dirt), the squash, the tumble's end.
fn land(st: &mut Fling, h: f32, k: f32) {
    let mut seed = (st.x.to_bits() ^ st.z.to_bits().rotate_left(7) ^ 0x9E37_79B9) | 1;
    let mut rnd = move || { seed ^= seed << 13; seed ^= seed >> 17; seed ^= seed << 5; (seed % 10_000) as f32 / 10_000.0 };
    let (x, z) = (st.x, st.z);
    if st.ground == Ground::Water {
        st.wet = true; st.wet_t = 0.0; st.sink_v = 2.4 * k; st.ring_at = 0.5; st.om = -st.th * 6.0; // water rights it fast
        // a crown of droplets thrown up and out, then the rings
        for i in 0..(10.0 + 16.0 * k) as usize {
            let a = i as f32 * 2.399 + rnd() * 0.6;
            let out = h * (0.25 + 0.55 * rnd()) * (0.5 + 0.5 * k);
            let up = h * (1.5 + 2.0 * rnd()) * (0.5 + 0.5 * k);
            let col = Color32::from_rgba_unmultiplied(225, 238, 246, (150.0 + 80.0 * rnd()) as u8);
            st.bits.push(Bit { p: [x + a.cos() * h * 0.11, -h * 0.01, z + a.sin() * h * 0.16], v: [a.cos() * out, -up, a.sin() * out * 1.4], age: 0.0, life: 1.6, r: 2.0 + 2.2 * rnd(), col, drop: true });
        }
        for (i, sp) in [0.55f32, 0.36, 0.22].iter().enumerate() {
            st.rings.push(Ring { x, z, age: -(i as f32) * 0.12, life: 1.6 + i as f32 * 0.3, r0: h * 0.1, speed: h * sp * (0.6 + 0.4 * k) });
        }
    } else {
        st.sq_v += 5.5 * k; // the thud
        let base = match st.ground { Ground::Snow => Color32::from_rgb(240, 244, 248), _ => st.dust };
        let col = base.lerp_to_gamma(Color32::WHITE, 0.22);
        for i in 0..(8.0 + 12.0 * k) as usize {
            let a = i as f32 * 2.399 + rnd() * 0.5;
            let sp = h * (0.25 + 0.5 * rnd()) * (0.5 + 0.6 * k);
            let alpha = if st.ground == Ground::Snow { 150.0 } else { 110.0 } * (0.6 + 0.4 * rnd());
            st.bits.push(Bit { p: [x + a.cos() * h * 0.05, -h * 0.01, z + a.sin() * h * 0.05], v: [a.cos() * sp, -h * (0.05 + 0.2 * rnd()) * k, a.sin() * sp * 1.6], age: 0.0, life: 0.7 + 0.5 * rnd(),
                r: h * (0.018 + 0.02 * rnd()), col: Color32::from_rgba_unmultiplied(col.r(), col.g(), col.b(), alpha as u8), drop: false });
        }
    }
}

/// Paints the player (`meshes`, drawn for `model`) where the throw has it, with its shadow and the effects.
pub(super) fn paint(app: &mut App, ui: &egui::Ui, model: Rect, meshes: Vec<Mesh>) {
    let st = app.state::<Fling>();
    let p = ui.painter();
    let (h, c) = (model.height(), model.center());
    let hf = h / 2.0;
    if !st.live {
        p.add(egui::Shape::ellipse_filled(pos2(c.x, model.bottom() - 2.0), vec2(h * 0.17, h * 0.025), Color32::from_black_alpha(110)));
        p.extend(meshes.into_iter().map(egui::Shape::mesh));
        return;
    }
    let (s, lift) = proj(h, st.z);
    let ground_y = |z: f32| { let (s, l) = proj(h, z); c.y + l + hf * s };
    let at = |q: [f32; 3]| { let (s, l) = proj(h, q[2]); (pos2(c.x + q[0] * s, c.y + l + (hf + q[1]) * s), s) };
    let feet = pos2(c.x + st.x * s, ground_y(st.z));
    let air = (-st.y / (h * 0.9)).clamp(0.0, 1.0);
    // the shadow: shrinks and fades as it rises; none in water
    if !st.wet {
        let a = (1.0 - 0.75 * air) * (0.5 + 0.5 * s);
        p.add(egui::Shape::ellipse_filled(feet + vec2(0.0, -2.0 * s), vec2(h * 0.17 * s * (1.0 - 0.4 * air), h * 0.025 * s * (1.0 - 0.4 * air)), Color32::from_black_alpha((110.0 * a) as u8)));
    }
    // the body: squash about the feet, roll about the middle, scale with distance, sink into water
    let sink = st.sink * h * s;
    let (sn, cs) = st.th.sin_cos();
    let rest_feet = model.bottom();
    let (sx, sy) = (1.0 + st.sq * 0.6, 1.0 - st.sq);
    let off = vec2(st.x * s, st.y * s + lift + sink);
    let xf = |v: Pos2| {
        let q = pos2(c.x + (v.x - c.x) * sx, rest_feet + (v.y - rest_feet) * sy);
        let (dx, dy) = (q.x - c.x, q.y - c.y);
        pos2(c.x + (dx * cs - dy * sn) * s, c.y + (dx * sn + dy * cs) * s) + off
    };
    let body = if st.sink > 0.002 { p.with_clip_rect(Rect::from_min_max(p.clip_rect().min, pos2(p.clip_rect().max.x, feet.y))) } else { p.clone() };
    let haze = if st.z > h * 0.3 { Color32::from_gray((255.0 * (0.78 + 0.22 * s)) as u8) } else { Color32::WHITE };
    for mut m in meshes {
        for v in &mut m.vertices {
            v.pos = xf(v.pos);
            if haze != Color32::WHITE && v.color.a() == 255 { v.color = v.color * haze; }
        }
        body.add(egui::Shape::mesh(m));
    }
    // where the body meets the water: a soft bright line, darker water just below
    if st.sink > 0.01 {
        let w = h * 0.2 * s;
        let foam = (1.0 - st.wet_t / 0.5).clamp(0.0, 1.0);
        if foam > 0.0 { p.add(egui::Shape::ellipse_filled(feet, vec2(w * (1.0 + 0.5 * (1.0 - foam)), w * 0.26), Color32::from_rgba_unmultiplied(235, 244, 250, (90.0 * foam) as u8))); }
        p.add(egui::Shape::ellipse_filled(feet + vec2(0.0, 1.0), vec2(w, w * 0.22), Color32::from_rgba_unmultiplied(20, 40, 60, 40)));
        p.add(egui::Shape::ellipse_stroke(feet, vec2(w * 0.85, w * 0.18), Stroke::new(1.2, Color32::from_rgba_unmultiplied(230, 240, 248, 90))));
    }
    // ripples
    for r in &st.rings {
        if r.age < 0.0 { continue; }
        let u = r.age / r.life;
        let (q, s) = at([r.x, 0.0, r.z]);
        let rad = (r.r0 + r.speed * r.age) * s;
        let a = ((1.0 - u).powf(1.6) * 120.0) as u8;
        p.add(egui::Shape::ellipse_stroke(q, vec2(rad, rad * 0.26), Stroke::new(1.3 * s.max(0.5), Color32::from_rgba_unmultiplied(225, 238, 246, a))));
    }
    // droplets as short streaks along their motion; dust as soft growing puffs
    for b in &st.bits {
        let u = b.age / b.life;
        let (q, s) = at(b.p);
        if b.drop {
            let (q2, _) = at([b.p[0] - b.v[0] * 0.03, b.p[1] - b.v[1] * 0.03, b.p[2] - b.v[2] * 0.03]);
            let col = b.col.gamma_multiply(1.0 - u * u);
            let w = b.r * s.max(0.4);
            p.line_segment([q2, q], Stroke::new(w * 0.8, col.gamma_multiply(0.6)));
            p.circle_filled(q, w * 0.6, col);
        } else {
            let rad = b.r * s * (1.0 + 1.8 * u);
            let a = (1.0 - u).powi(2);
            p.circle_filled(q, rad * 1.6, b.col.gamma_multiply(a * 0.3)); // soft edge
            p.circle_filled(q, rad, b.col.gamma_multiply(a * 0.7));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn wrap_is_bounded() {
        for a in [0.0f32, 3.5, -3.5, 1e9, -1e9, f32::INFINITY, f32::NAN, 7.0 * std::f32::consts::PI] {
            let w = wrap(a);
            assert!(w.is_finite() && (-std::f32::consts::PI..=std::f32::consts::PI).contains(&w), "{a} -> {w}");
        }
        assert!((wrap(3.0 * std::f32::consts::PI / 2.0) + std::f32::consts::PI / 2.0).abs() < 1e-4);
    }

    #[test]
    fn grounds() {
        assert_eq!(classify(Color32::from_rgb(52, 92, 170)), Ground::Water); // deep water
        assert_eq!(classify(Color32::from_rgb(70, 120, 125)), Ground::Water); // shallow teal
        assert_eq!(classify(Color32::from_rgb(219, 207, 163)), Ground::Sand);
        assert_eq!(classify(Color32::from_rgb(240, 244, 248)), Ground::Snow);
        assert_eq!(classify(Color32::from_rgb(95, 140, 60)), Ground::Dirt); // grass
        assert_eq!(classify(Color32::from_rgb(120, 85, 60)), Ground::Dirt); // dirt
    }
}
