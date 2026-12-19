# Renders the gun sprites. Usage: build.py preview|final outdir [names...]
# The reference screen is 1560x720 (a phone on its side at half resolution) with the camera
# centre at (780, 360). The picture is rendered with extra room on the right and bottom, so
# the parts normally off-screen are there when the gun kicks or drops.
import sys, os, math, subprocess, json
import numpy as np
from PIL import Image
import models

REF_W, REF_H, REF_F = 1560, 720, 0.95 * 720
EXTRA_R, EXTRA_B = 300, 420
HERE = os.path.dirname(os.path.abspath(__file__))

def project(pose, p, scale):
    px, py, pz, yaw, pitch = pose
    cy_, sy_ = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))
    x, y, z = p
    y2 = y * cp + z * sp; z2 = -y * sp + z * cp
    x3 = x * cy_ + z2 * sy_; z3 = -x * sy_ + z2 * cy_
    X, Y, Z = x3 + px, y2 + py, z3 + pz
    f = REF_F * scale
    return (REF_W / 2 * scale + f * X / Z, REF_H / 2 * scale - f * Y / Z, f / Z)

def render(name, scale, ss, outdir):
    model, muzzle = models.MODELS[name]()
    pose = models.POSES[name]
    W, H = int((REF_W + EXTRA_R) * scale), int((REF_H + EXTRA_B) * scale)
    scene = os.path.join(outdir, name + '.scene')
    with open(scene, 'w') as f:
        f.write(f"{W} {H} {REF_F * scale} {REF_W / 2 * scale} {REF_H / 2 * scale} {ss}\n")
        f.write(' '.join(str(v) for v in pose) + '\n')
        f.write(' '.join(f"{v:.5f}" for v in model.bounds()) + '\n')
        f.write(f"{len(models.MATS)}\n")
        for mt in models.MATS: f.write(' '.join(str(v) for v in mt) + '\n')
        f.write(f"{len(model.prims)}\n")
        for (t, op, mat, k, p, bc, br) in model.prims:
            f.write(f"{t} {op} {mat} {k} " + ' '.join(f"{v:.6f}" for v in p) + ' ' + ' '.join(f"{v:.6f}" for v in bc) + f" {br:.6f}\n")
    raw = os.path.join(outdir, name + '.rgba')
    subprocess.run([os.path.join(HERE, 'render'), scene, raw], check=True)
    img = Image.frombytes('RGBA', (W, H), open(raw, 'rb').read())
    os.remove(raw); os.remove(scene)
    return img, project(pose, muzzle, scale), len(model.prims)

def main():
    mode, outdir = sys.argv[1], sys.argv[2]
    names = sys.argv[3:] or list(models.MODELS)
    os.makedirs(outdir, exist_ok=True)
    if mode == 'preview':
        scale, ss = 0.5, 2
        tiles = []
        for name in names:
            img, mz, n = render(name, scale, ss, outdir)
            W, H = img.size
            bg = Image.new('RGBA', (W, H), (118, 148, 108, 255))
            sky = Image.new('RGBA', (W, int(REF_H * scale * 0.45)), (150, 185, 220, 255)); bg.paste(sky, (0, 0))
            bg.alpha_composite(img)
            a = np.array(bg)
            fw, fh = int(REF_W * scale), int(REF_H * scale)
            a[fh:, :, :3] = a[fh:, :, :3] // 3; a[:, fw:, :3] = a[:, fw:, :3] // 3      # dim what is off-screen
            cx, cy = fw // 2, fh // 2
            a[cy - 1:cy + 1, cx - 14:cx + 14, :3] = 255; a[cy - 14:cy + 14, cx - 1:cx + 1, :3] = 255
            mx, my = int(mz[0]), int(mz[1]); a[max(my - 2, 0):my + 2, max(mx - 2, 0):mx + 2, :3] = (255, 0, 0)
            tiles.append(Image.fromarray(a)); print(name, 'prims', n, 'muzzle', mz)
        sheet = Image.new('RGB', (tiles[0].width, sum(t.height for t in tiles)))
        y = 0
        for t in tiles: sheet.paste(t.convert('RGB'), (0, y)); y += t.height
        sheet.save(os.path.join(outdir, 'preview.png'))
    elif mode == 'inspect':
        for name in names:
            img, mz, n = render(name, 1.0, 1, outdir)
            bg = Image.new('RGBA', img.size, (118, 148, 108, 255)); bg.alpha_composite(img)
            a = np.array(img); ys, xs = np.nonzero(a[:, :, 3] > 0)
            box = (max(xs.min() - 10, 0), max(ys.min() - 10, 0), min(xs.max() + 10, REF_W), min(ys.max() + 10, REF_H))
            bg.crop(box).convert('RGB').save(os.path.join(outdir, f"inspect_{name}.png")); print(name, box)
    else:
        scale, ss = 1.5, 3
        meta = {'refW': REF_W * scale, 'refH': REF_H * scale}
        for name in names:
            img, mz, n = render(name, scale, ss, outdir)
            a = np.array(img)
            ys, xs = np.nonzero(a[:, :, 3] > 0)
            x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
            img.crop((x0, y0, x1, y1)).save(os.path.join(outdir, f"gun_{name}.png"), optimize=False)
            meta[name] = dict(left=int(x0), top=int(y0), width=int(x1 - x0), height=int(y1 - y0), muzzleX=round(mz[0], 1), muzzleY=round(mz[1], 1), muzzlePxPerM=round(mz[2], 1))
            print(name, meta[name])
        json.dump(meta, open(os.path.join(outdir, 'meta.json'), 'w'), indent=1)

main()
