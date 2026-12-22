# Orbit's capes

All drawings are Orbit's own. Objects are modelled in Blender (`scenes*.py`, `eye.py`) and rendered like product photos:
real materials and softboxes (`cinelooks.py`, `cine.py`). `grade.py` puts them in front of a haze, fire, bokeh or water
and does the film grading; it is also the list of capes. `space.py` computes what needs no model: the black hole (light
traced round it), planets, the moon, nebula, northern lights, storm, fireworks.

```
blender -b --factory-startup -P scripts/capes/cine.py -- all swords rose      # every frame -> renders/ (processor only, idle priority; CORES=4)
blender -b --factory-startup -P scripts/capes/cine.py -- 6 swords             # one frame
STEP=2 ... cine.py -- all swords; python scripts/capes/tween.py swords 40          # half the frames, the rest by optical flow
blender -b --factory-startup -P scripts/capes/eye.py -- all [dragon]          # the burning eye, the dragon's eye
python scripts/capes/grade.py view 0,20 void pack-rose-ocean                  # view.png
python scripts/capes/grade.py out assets/capes [cape ...]                     # the finished files
```

`scenes.py -- all tattoo` makes the snake sword's line art (`space.py` inks it).

Every cape is one plain black cape with the picture printed on its back: sides, top and lining stay black, and the glow
runs out into the cloth (`onblack`, `layout` in `grade.py`).

A cape is three files in `assets/capes`:

- `<id>.jpg`: the whole 64 x 32 layout, 20 px to the unit (1280 x 640), standing still.
- `<id>.live.jpg`: the front only (200 x 320), every frame, one under the other; 50 ms each.
- `<id>.glow.jpg`: how much of it shines in the dark, half as big, in grey. Left out when nothing does.

`Capes.java` (game) and `native/src/pages/skins/capes.rs` (launcher) read them. New capes go at the END of `pack.txt`:
a skin stores its cape as a number.

What works: one clear subject, bright on near-black, no outlines, no noise for its own sake. Look at it 44 px wide too.
