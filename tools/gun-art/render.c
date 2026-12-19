// Offline renderer for the gun artwork. Reads a scene of rounded boxes, cones,
// capsules and ellipsoids (signed distance shapes), ray-marches it with soft
// shadows, ambient occlusion and highlights, and writes raw RGBA.
// Build: gcc -O3 -march=native -ffast-math -fopenmp render.c -o render -lm
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <string.h>

typedef struct { float x, y, z; } V;
static inline V v(float x, float y, float z) { V r = {x, y, z}; return r; }
static inline V add(V a, V b) { return v(a.x + b.x, a.y + b.y, a.z + b.z); }
static inline V sub(V a, V b) { return v(a.x - b.x, a.y - b.y, a.z - b.z); }
static inline V mul(V a, float s) { return v(a.x * s, a.y * s, a.z * s); }
static inline float dot(V a, V b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
static inline float len(V a) { return sqrtf(dot(a, a)); }
static inline V norm(V a) { float l = len(a); return l > 0 ? mul(a, 1.0f / l) : a; }
static inline float clampf(float x, float a, float b) { return x < a ? a : (x > b ? b : x); }
static inline float maxf(float a, float b) { return a > b ? a : b; }
static inline float minf(float a, float b) { return a < b ? a : b; }

#define NPAR 20
typedef struct { int type, op, mat; float k; float p[NPAR]; V bc; float br; } Prim;
typedef struct { float r, g, b, spec, shin; } Mat;

static Prim *prims; static int np;
static Mat *mats; static int nm;

static float sd_rbox(const Prim *q, V p) {
    V d = sub(p, v(q->p[0], q->p[1], q->p[2]));
    const float *m = &q->p[7];
    V l = v(m[0] * d.x + m[1] * d.y + m[2] * d.z, m[3] * d.x + m[4] * d.y + m[5] * d.z, m[6] * d.x + m[7] * d.y + m[8] * d.z);
    int axis = (int)q->p[16];
    if (axis) {
        float s = q->p[17], n = q->p[18];
        float *c = axis == 1 ? &l.x : (axis == 2 ? &l.y : &l.z);
        *c -= s * clampf(roundf(*c / s), -n, n);
    }
    float r = q->p[6];
    V a = v(fabsf(l.x) - (q->p[3] - r), fabsf(l.y) - (q->p[4] - r), fabsf(l.z) - (q->p[5] - r));
    V o = v(maxf(a.x, 0), maxf(a.y, 0), maxf(a.z, 0));
    return len(o) + minf(maxf(a.x, maxf(a.y, a.z)), 0) - r;
}

static float sd_cone(const Prim *q, V p) {
    V a = v(q->p[0], q->p[1], q->p[2]), b = v(q->p[3], q->p[4], q->p[5]);
    float rd = q->p[8], ra = q->p[6] - rd, rb = q->p[7] - rd;
    V ab = sub(b, a); float L = len(ab); V u = mul(ab, 1.0f / L);
    a = add(a, mul(u, rd)); b = sub(b, mul(u, rd));
    float rba = rb - ra, baba = dot(sub(b, a), sub(b, a)), papa = dot(sub(p, a), sub(p, a)), paba = dot(sub(p, a), sub(b, a)) / baba;
    float x = sqrtf(maxf(papa - paba * paba * baba, 0));
    float cax = maxf(0.0f, x - ((paba < 0.5f) ? ra : rb));
    float cay = fabsf(paba - 0.5f) - 0.5f;
    float k = rba * rba + baba;
    float f = clampf((rba * (x - ra) + paba * baba) / k, 0.0f, 1.0f);
    float cbx = x - ra - f * rba, cby = paba - f;
    float s = (cbx < 0.0f && cay < 0.0f) ? -1.0f : 1.0f;
    return s * sqrtf(minf(cax * cax + cay * cay * baba, cbx * cbx + cby * cby * baba)) - rd;
}

static float sd_capsule(const Prim *q, V p) {
    V a = v(q->p[0], q->p[1], q->p[2]), b = v(q->p[3], q->p[4], q->p[5]);
    V pa = sub(p, a), ba = sub(b, a);
    float h = clampf(dot(pa, ba) / dot(ba, ba), 0, 1);
    return len(sub(pa, mul(ba, h))) - q->p[6];
}

static float sd_ellipsoid(const Prim *q, V p) {
    V d = sub(p, v(q->p[0], q->p[1], q->p[2]));
    V r = v(q->p[3], q->p[4], q->p[5]);
    float k0 = len(v(d.x / r.x, d.y / r.y, d.z / r.z));
    float k1 = len(v(d.x / (r.x * r.x), d.y / (r.y * r.y), d.z / (r.z * r.z)));
    return k1 > 0 ? k0 * (k0 - 1.0f) / k1 : -minf(r.x, minf(r.y, r.z));
}

static inline float sd(const Prim *q, V p) {
    switch (q->type) {
        case 0: return sd_rbox(q, p);
        case 1: return sd_cone(q, p);
        case 2: return sd_capsule(q, p);
        default: return sd_ellipsoid(q, p);
    }
}

static float map(V p, int *mat) {
    float d = 1e9f; int m = 0;
    for (int i = 0; i < np; i++) {
        const Prim *q = &prims[i];
        float lb = len(sub(p, q->bc)) - q->br;
        if (q->op == 0) {
            if (lb > d) continue;
            float e = sd(q, p);
            if (e < d) { d = e; m = q->mat; }
        } else if (q->op == 1) {
            if (lb > 0 && d > -lb) continue;
            float e = -sd(q, p);
            if (e > d) { d = e; if (q->mat >= 0) m = q->mat; }
        } else {
            if (lb > d + q->k) continue;
            float e = sd(q, p);
            float h = clampf(0.5f + 0.5f * (d - e) / q->k, 0, 1);
            float nd = d * (1 - h) + e * h - q->k * h * (1 - h);
            if (e < d) m = q->mat;
            d = nd;
        }
    }
    if (mat) *mat = m;
    return d;
}

static V normal_at(V p) {
    const float e = 0.00025f;
    float a = map(add(p, v(e, -e, -e)), 0), b = map(add(p, v(-e, -e, e)), 0), c = map(add(p, v(-e, e, -e)), 0), d = map(add(p, v(e, e, e)), 0);
    return norm(v(a - b - c + d, -a - b + c + d, -a + b - c + d));
}

static float shadow(V p, V l) {
    float res = 1.0f, t = 0.003f;
    for (int i = 0; i < 48 && t < 0.6f; i++) {
        float h = map(add(p, mul(l, t)), 0);
        if (h < 0.0002f) return 0.0f;
        res = minf(res, 14.0f * h / t);
        t += clampf(h, 0.003f, 0.04f);
    }
    return clampf(res, 0, 1);
}

static float occlusion(V p, V n) {
    float occ = 0, sca = 1.0f;
    for (int i = 1; i <= 5; i++) {
        float hr = 0.004f * i * i * 0.5f + 0.002f;
        float d = map(add(p, mul(n, hr)), 0);
        occ += (hr - d) * sca; sca *= 0.75f;
    }
    return clampf(1.0f - 22.0f * occ, 0, 1);
}

int main(int argc, char **argv) {
    if (argc < 3) { fprintf(stderr, "usage: render scene.txt out.rgba\n"); return 1; }
    FILE *f = fopen(argv[1], "r"); if (!f) return 1;
    int W, H, SS; float F, CX, CY, px, py, pz, yaw, pitch, bb[6];
    if (fscanf(f, "%d %d %f %f %f %d", &W, &H, &F, &CX, &CY, &SS) != 6) return 1;
    if (fscanf(f, "%f %f %f %f %f", &px, &py, &pz, &yaw, &pitch) != 5) return 1;
    for (int i = 0; i < 6; i++) if (fscanf(f, "%f", &bb[i]) != 1) return 1;
    if (fscanf(f, "%d", &nm) != 1) return 1;
    mats = malloc(sizeof(Mat) * nm);
    for (int i = 0; i < nm; i++) if (fscanf(f, "%f %f %f %f %f", &mats[i].r, &mats[i].g, &mats[i].b, &mats[i].spec, &mats[i].shin) != 5) return 1;
    if (fscanf(f, "%d", &np) != 1) return 1;
    prims = malloc(sizeof(Prim) * np);
    for (int i = 0; i < np; i++) {
        Prim *q = &prims[i];
        if (fscanf(f, "%d %d %d %f", &q->type, &q->op, &q->mat, &q->k) != 4) return 1;
        for (int j = 0; j < NPAR; j++) if (fscanf(f, "%f", &q->p[j]) != 1) return 1;
        if (fscanf(f, "%f %f %f %f", &q->bc.x, &q->bc.y, &q->bc.z, &q->br) != 4) return 1;
    }
    fclose(f);

    float cyw = cosf(yaw * M_PI / 180), syw = sinf(yaw * M_PI / 180), cp = cosf(pitch * M_PI / 180), sp = sinf(pitch * M_PI / 180);
    // camera space -> gun space (undo yaw, then pitch)
    #define TOLOCAL(a) ({ V _a = (a); float _x = cyw * _a.x - syw * _a.z, _z2 = syw * _a.x + cyw * _a.z; v(_x, cp * _a.y - sp * _z2, sp * _a.y + cp * _z2); })
    V origin = TOLOCAL(v(-px, -py, -pz));
    V key = TOLOCAL(norm(v(-0.55f, 0.75f, -0.40f)));
    V fill = TOLOCAL(norm(v(0.70f, 0.25f, -0.55f)));
    V up = TOLOCAL(v(0, 1, 0));

    unsigned char *out = calloc((size_t)W * H * 4, 1);
    #pragma omp parallel for schedule(dynamic, 4)
    for (int y = 0; y < H; y++) {
        for (int x = 0; x < W; x++) {
            float ar = 0, ag = 0, ab = 0, cov = 0;
            for (int sy = 0; sy < SS; sy++) for (int sx = 0; sx < SS; sx++) {
                float fx = x + (sx + 0.5f) / SS, fy = y + (sy + 0.5f) / SS;
                V dir = TOLOCAL(norm(v((fx - CX) / F, -(fy - CY) / F, 1.0f)));
                // slab test against the scene box
                float t0 = 0.0f, t1 = 1e9f; int miss = 0;
                float o[3] = {origin.x, origin.y, origin.z}, dd[3] = {dir.x, dir.y, dir.z};
                for (int a = 0; a < 3; a++) {
                    if (fabsf(dd[a]) < 1e-9f) { if (o[a] < bb[a] || o[a] > bb[a + 3]) miss = 1; continue; }
                    float ta = (bb[a] - o[a]) / dd[a], tb = (bb[a + 3] - o[a]) / dd[a];
                    if (ta > tb) { float tt = ta; ta = tb; tb = tt; }
                    t0 = maxf(t0, ta); t1 = minf(t1, tb);
                }
                if (miss || t0 > t1) continue;
                float t = t0; int hit = 0, m = 0;
                for (int i = 0; i < 220 && t < t1; i++) {
                    float d = map(add(origin, mul(dir, t)), &m);
                    if (d < 0.00012f) { hit = 1; break; }
                    t += d;
                }
                if (!hit) continue;
                V p = add(origin, mul(dir, t));
                V n = normal_at(p);
                map(p, &m);
                const Mat *mt = &mats[m];
                V ps = add(p, mul(n, 0.0006f));
                float ao = occlusion(p, n);
                float dif = maxf(dot(n, key), 0), sh = dif > 0 ? shadow(ps, key) : 0;
                float dif2 = maxf(dot(n, fill), 0);
                float sky = 0.5f + 0.5f * dot(n, up);
                V hv = norm(sub(key, dir));
                float spec = powf(maxf(dot(n, hv), 0), mt->shin) * mt->spec * sh;
                V hv2 = norm(sub(up, dir));
                float spec2 = powf(maxf(dot(n, hv2), 0), mt->shin * 0.5f) * mt->spec * 0.25f * ao;
                float fres = powf(1.0f - maxf(-dot(n, dir), 0), 4.0f) * 0.10f * ao * (0.4f + mt->spec);
                float li = (0.10f + 0.20f * sky) * ao + 1.10f * dif * sh + 0.16f * dif2 * ao;
                float r = mt->r * li + spec + spec2 + fres, g = mt->g * li + spec + spec2 + fres, b = mt->b * li + spec + spec2 + fres * 1.1f;
                ar += powf(clampf(r, 0, 1), 1 / 2.2f); ag += powf(clampf(g, 0, 1), 1 / 2.2f); ab += powf(clampf(b, 0, 1), 1 / 2.2f); cov += 1;
            }
            if (cov > 0) {
                unsigned char *px4 = out + ((size_t)y * W + x) * 4;
                px4[0] = (unsigned char)(255 * ar / cov + 0.5f); px4[1] = (unsigned char)(255 * ag / cov + 0.5f); px4[2] = (unsigned char)(255 * ab / cov + 0.5f);
                px4[3] = (unsigned char)(255 * cov / (SS * SS) + 0.5f);
            }
        }
    }
    FILE *o = fopen(argv[2], "wb"); fwrite(out, 1, (size_t)W * H * 4, o); fclose(o);
    return 0;
}
