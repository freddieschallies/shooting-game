# Gun artwork

The gun pictures in `app/src/main/res/drawable-nodpi/` are rendered from 3D models by the files here.
They are not part of the app build; run them only to change how a gun looks.

- `models.py` — the three guns, built from rounded boxes, cylinders and capsules, and where each sits in front of the player
- `render.c` — the renderer (soft shadows, shading, highlights)
- `build.py` — renders and crops the pictures and prints the placement numbers used in `GunSprites.kt`

```
gcc -O3 -march=native -ffast-math -fopenmp render.c -o render -lm
python3 build.py preview out      # quick look at all three
python3 build.py final out        # full quality: gun_*.png and meta.json
```

After a final render, copy `out/gun_*.png` into `drawable-nodpi/` and the numbers from `out/meta.json`
into `PLACES` in `GunSprites.kt`. Needs Python with numpy and Pillow.
