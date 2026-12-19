# Gun models for the offline renderer. Units are metres. x = right, y = up, z = forward along the barrel.
import math

MATS = [
    (0.024, 0.026, 0.030, 0.20, 18),   # 0 black polymer
    (0.038, 0.041, 0.047, 0.55, 46),   # 1 dark anodised / parkerised metal
    (0.200, 0.200, 0.210, 0.70, 60),   # 2 worn bright steel
    (0.340, 0.265, 0.170, 0.12, 14),   # 3 tan polymer
    (0.125, 0.150, 0.085, 0.12, 14),   # 4 olive stock
    (0.050, 0.050, 0.055, 0.06, 8),    # 5 glove
    (0.020, 0.045, 0.110, 1.00, 180),  # 6 lens glass
    (0.090, 0.105, 0.070, 0.03, 6),    # 7 sleeve cloth
    (0.550, 0.060, 0.040, 0.30, 30),   # 8 red accent
    (0.015, 0.015, 0.016, 0.05, 6),    # 9 dark recess / rubber
    (0.800, 0.800, 0.780, 0.20, 20),   # 10 white sight dot
    (0.075, 0.075, 0.080, 0.10, 10),   # 11 glove knuckle pad
]

def rot_x(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[1, 0, 0], [0, c, -s], [0, s, c]]
def rot_y(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, 0, s], [0, 1, 0], [-s, 0, c]]
def rot_z(deg):
    c, s = math.cos(math.radians(deg)), math.sin(math.radians(deg))
    return [[c, -s, 0], [s, c, 0], [0, 0, 1]]
def mm(a, b): return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]

class Model:
    def __init__(self): self.prims = []
    def _add(self, type_, op, mat, k, params, bc, br):
        p = list(params) + [0.0] * (20 - len(params))
        self.prims.append((type_, op, mat, k, p, bc, br))
    def box(self, x0, x1, y0, y1, z0, z1, r=0.002, mat=1, tilt=0.0, rot=None, op=0, k=0.0, rep=None):
        """Rounded box by its extents. tilt turns it about X around its top edge; rot=(rx,ry,rz) about its centre."""
        hx, hy, hz = (x1 - x0) / 2, (y1 - y0) / 2, (z1 - z0) / 2
        c = [(x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2]
        R = [[1, 0, 0], [0, 1, 0], [0, 0, 1]]
        if tilt:
            R = rot_x(tilt)
            ct, st = math.cos(math.radians(tilt)), math.sin(math.radians(tilt))
            c = [c[0], y1 - hy * ct, (z0 + z1) / 2 - hy * st]
        if rot:
            R = mm(rot_z(rot[2]), mm(rot_y(rot[1]), rot_x(rot[0])))
        M = [R[j][i] for i in range(3) for j in range(3)]   # transpose, row-major: local = M * (p - c)
        axis, sp, n = rep if rep else (0, 1.0, 0)
        r = min(r, hx, hy, hz)
        br = math.sqrt(hx * hx + hy * hy + hz * hz) + (sp * n if rep else 0)
        self._add(0, op, mat, k, c + [hx, hy, hz, r] + M + [axis, sp, n], c, br)
    def cyl(self, a, b, ra, rb=None, rd=0.0, mat=1, op=0, k=0.0):
        rb = ra if rb is None else rb
        mid = [(a[i] + b[i]) / 2 for i in range(3)]
        L = math.dist(a, b)
        self._add(1, op, mat, k, list(a) + list(b) + [ra, rb, rd], mid, L / 2 + max(ra, rb))
    def cap(self, a, b, r, mat=5, op=0, k=0.0):
        mid = [(a[i] + b[i]) / 2 for i in range(3)]
        self._add(2, op, mat, k, list(a) + list(b) + [r], mid, math.dist(a, b) / 2 + r)
    def ell(self, c, r, mat=5, op=0, k=0.0):
        self._add(3, op, mat, k, list(c) + list(r), list(c), max(r))
    def bounds(self):
        lo = [min(p[5][i] - p[6] for p in self.prims if p[1] != 1) for i in range(3)]
        hi = [max(p[5][i] + p[6] for p in self.prims if p[1] != 1) for i in range(3)]
        return lo + hi

def rail(m, y, z0, z1, mat=1):
    """Picatinny rail along the top: a base with a row of teeth."""
    m.box(-.0105, .0105, y, y + .005, z0, z1, r=.0005, mat=mat)
    n = int((z1 - z0) / 0.010 / 2) - 0
    zc = (z0 + z1) / 2
    m.box(-.0105, .0105, y + .0045, y + .0085, zc - .0026, zc + .0026, r=.0006, mat=mat, rep=(3, 0.010, n))

def hand_on_grip(m, top_y, z_mid, tilt, sleeve=True):
    """Right hand wrapped round a pistol grip: we look at it from behind, above and the left."""
    t = math.tan(math.radians(tilt))
    def zz(y): return z_mid + (y - top_y) * t            # the grip leans back as it goes down
    # heel and back of the hand, on the right and behind the grip
    m.ell([0.016, top_y - 0.050, zz(top_y - 0.050) - 0.012], [0.020, 0.046, 0.026], mat=5)
    m.ell([0.004, top_y - 0.014, zz(top_y - 0.014) - 0.026], [0.021, 0.020, 0.017], mat=5, op=2, k=0.012)
    # thumb, along the left side pointing forward
    m.cap([-0.012, top_y - 0.020, zz(top_y - 0.02) - 0.024], [-0.0175, top_y - 0.008, zz(top_y) + 0.030], 0.0098, mat=5, op=2, k=0.008)
    m.cap([-0.0175, top_y - 0.008, zz(top_y) + 0.030], [-0.0165, top_y - 0.004, zz(top_y) + 0.052], 0.0090, mat=5, op=2, k=0.004)
    # three fingers coming round the front, tips on the left side
    for i, fy in enumerate((0.040, 0.060, 0.079)):
        y = top_y - fy
        zf = zz(y) + 0.030
        m.cap([0.014, y, zf - 0.006], [-0.006, y, zf + 0.004], 0.0092, mat=5, op=2, k=0.004)
        m.cap([-0.006, y, zf + 0.004], [-0.0165, y - 0.002, zf - 0.016], 0.0088, mat=5, op=2, k=0.004)
    # knuckle pad on the back of the hand
    m.ell([0.030, top_y - 0.040, zz(top_y - 0.04) - 0.004], [0.007, 0.022, 0.014], mat=11, op=2, k=0.004)
    if sleeve:
        w = [0.022, top_y - 0.090, zz(top_y - 0.09) - 0.022]
        e = [0.110, top_y - 0.330, zz(top_y - 0.09) - 0.230]
        m.cyl(w, [w[0] + 0.012, w[1] - 0.03, w[2] - 0.026], 0.031, 0.034, rd=0.008, mat=5, op=2, k=0.010)
        m.cyl([w[0] + 0.012, w[1] - 0.03, w[2] - 0.026], e, 0.036, 0.050, rd=0.006, mat=7)

def support_hand(m, y_under, z, half_w):
    """Left hand cupping the fore-end from below, thumb up the left side."""
    m.box(-half_w - 0.006, half_w + 0.006, y_under - 0.026, y_under + 0.004, z - 0.046, z + 0.046, r=0.014, mat=5)
    m.cap([-half_w - 0.004, y_under - 0.006, z - 0.030], [-half_w - 0.0045, y_under + 0.034, z + 0.016], 0.0105, mat=5, op=2, k=0.008)
    for i in range(4):
        zf = z - 0.033 + i * 0.022
        m.cap([half_w + 0.004, y_under - 0.004, zf], [half_w + 0.0045, y_under + 0.036, zf + 0.004], 0.0095, mat=5, op=2, k=0.006)
    w = [-0.004, y_under - 0.030, z - 0.040]
    m.cyl(w, [-0.030, y_under - 0.070, z - 0.100], 0.031, 0.034, rd=0.008, mat=5, op=2, k=0.010)
    m.cyl([-0.030, y_under - 0.070, z - 0.100], [-0.060, y_under - 0.230, z - 0.400], 0.037, 0.052, rd=0.006, mat=7)

def pistol():
    m = Model()
    # slide
    m.box(-.0128, .0128, 0, .027, 0, .186, r=.0032, mat=1)
    m.box(-.0140, -.0120, .004, .022, .020, .0224, r=.0002, mat=9, op=1, rep=(3, .004, 4))     # rear grip cuts
    m.box(-.0140, -.0120, .004, .022, .154, .1564, r=.0002, mat=9, op=1, rep=(3, .004, 3))     # front grip cuts
    m.box(-.0020, .0140, .019, .030, .088, .124, r=.001, mat=9, op=1)                           # ejection port
    m.box(-.0015, .0105, .012, .0235, .089, .123, r=.002, mat=2)                                # barrel hood
    m.cyl([0, .0135, .180], [0, .0135, .1925], .0068, mat=2, rd=.001)                           # muzzle
    # sights
    m.box(-.0088, .0088, .027, .0345, .005, .017, r=.001, mat=0)
    m.box(-.0024, .0024, .0295, .036, .003, .019, r=.0003, mat=9, op=1)
    m.ell([-.0056, .0312, .0048], [.0013, .0013, .0006], mat=10)
    m.ell([.0056, .0312, .0048], [.0013, .0013, .0006], mat=10)
    m.box(-.0019, .0019, .027, .0335, .171, .181, r=.0006, mat=0)
    m.ell([0, .0312, .1708], [.0013, .0013, .0006], mat=10)
    # frame, trigger guard, grip
    m.box(-.0124, .0124, -.023, .002, .010, .180, r=.003, mat=0)
    m.box(-.0050, .0050, -.056, -.021, .098, .106, r=.002, mat=0)
    m.box(-.0050, .0050, -.058, -.051, .050, .106, r=.002, mat=0)
    m.box(-.0025, .0025, -.046, -.022, .072, .077, r=.001, mat=0, tilt=-12)
    m.box(-.0136, .0136, -.122, -.010, .000, .050, r=.007, mat=0, tilt=17)
    m.box(-.0100, .0100, -.012, .004, -.008, .012, r=.004, mat=0)                               # beavertail
    hand_on_grip(m, -0.008, 0.024, 17)
    return m, (0, .0135, .1925)

def rifle(ads=False):
    m = Model()
    # receivers
    m.box(-.0160, .0160, -.018, .030, 0, .200, r=.004, mat=1)
    m.box(-.0140, .0140, -.056, -.016, 0, .196, r=.004, mat=1)
    m.box(-.0146, .0146, -.088, -.016, .120, .196, r=.003, mat=1)                               # magazine well
    rail(m, .029, .002, .198)
    m.box(-.0165, .0165, .016, .027, -.014, .004, r=.002, mat=1)                                # charging handle
    m.box(-.0200, -.0150, .017, .026, -.014, -.004, r=.001, mat=1)
    # left side controls
    m.cyl([-.0170, -.031, .046], [-.0135, -.031, .046], .0062, mat=1, rd=.001)                  # selector
    m.box(-.0180, -.0160, -.034, -.028, .046, .066, r=.001, mat=1, rot=(0, 0, 0))
    m.box(-.0178, -.0158, -.030, -.004, .126, .141, r=.001, mat=1)                              # bolt catch
    m.cyl([-.0148, -.036, .012], [-.0135, -.036, .012], .0032, mat=2)
    m.cyl([-.0148, -.034, .186], [-.0135, -.034, .186], .0032, mat=2)
    m.ell([-.0168, -.0215, .046], [.0008, .0016, .0016], mat=8)                                 # fire mark
    # buffer tube and stock
    m.cyl([0, -.002, -.215], [0, -.002, 0], .0145, mat=1)
    m.cyl([0, -.002, -.014], [0, -.002, 0], .0185, mat=1, rd=.002)
    m.box(-.0175, .0175, -.080, .022, -.215, -.075, r=.007, mat=3)
    # grip, trigger, magazine
    m.box(-.0125, .0125, -.152, -.050, .010, .050, r=.006, mat=3, tilt=22)
    m.box(-.0040, .0040, -.090, -.084, .050, .122, r=.002, mat=1)
    m.box(-.0030, .0030, -.080, -.056, .078, .084, r=.001, mat=2, tilt=-10)
    m.box(-.0115, .0115, -.205, -.070, .128, .188, r=.004, mat=3, tilt=-7)
    m.box(-.0125, .0125, -.213, -.200, .150, .214, r=.003, mat=3, tilt=0, rot=(-7, 0, 0))
    # handguard with slots and a full-length top rail
    m.box(-.0190, .0190, -.022, .028, .200, .520, r=.009, mat=3)
    m.box(-.0230, -.0165, -.001, .007, .344, .376, r=.003, mat=9, op=1, rep=(3, .048, 2))
    m.box(-.0230, -.0165, -.001, .007, .2485, .2515, r=.001, mat=9, op=1)
    rail(m, .027, .204, .516, mat=3)
    m.box(-.0085, .0085, .0355, .044, .468, .506, r=.002, mat=1)                                # folded front sight
    # barrel and flash hider
    m.cyl([0, 0, .510], [0, 0, .640], .0085, mat=1)
    m.cyl([0, 0, .636], [0, 0, .692], .0112, mat=1, rd=.002)
    m.box(-.0030, .0030, -.02, .02, .652, .682, r=.001, mat=9, op=1)
    m.box(-.02, .02, -.0030, .0030, .652, .682, r=.001, mat=9, op=1)
    # red dot sight
    m.box(-.0120, .0120, .037, .052, .074, .116, r=.002, mat=1)
    m.cyl([0, .069, .060], [0, .069, .130], .0190, mat=1, rd=.003)
    if ads:
        # Looking down the sights: the tube is open, so you see through it.
        m.cyl([0, .069, .040], [0, .069, .150], .0172, mat=9, op=1)
    else:
        m.cyl([0, .069, .050], [0, .069, .0665], .0150, mat=6, op=1)
        m.cyl([0, .069, .1235], [0, .069, .140], .0150, mat=6, op=1)
    m.cyl([0, .086, .095], [0, .0965, .095], .0072, mat=1, rd=.001)
    m.cyl([.017, .069, .095], [.0285, .069, .095], .0072, mat=1, rd=.001)
    hand_on_grip(m, -0.052, 0.030, 22)
    support_hand(m, -0.022, 0.350, 0.019)
    return m, (0, 0, .692)

def sniper():
    m = Model()
    # stock: fore-end, wrist and butt
    m.box(-.0245, .0245, -.052, -.004, 0, .260, r=.013, mat=4)
    m.box(-.0215, .0215, -.048, -.004, .240, .470, r=.012, mat=4)
    m.box(-.0165, .0165, -.130, -.030, -.040, .018, r=.011, mat=4, tilt=26)
    m.box(-.0205, .0205, -.115, .008, -.215, -.045, r=.013, mat=4)
    m.box(-.0170, .0170, .004, .034, -.200, -.075, r=.009, mat=0)                               # cheek rest
    # action, bolt, barrel
    m.cyl([0, 0, 0], [0, 0, .225], .0172, mat=1)
    m.cyl([0, 0, -.034], [0, 0, 0], .0130, mat=1, rd=.003)
    m.cap([.016, -.002, .012], [.044, -.024, .004], .0050, mat=1)
    m.ell([.049, -.028, .003], [.011, .011, .011], mat=0)
    m.cyl([0, 0, .225], [0, 0, .840], .0148, .0106, mat=1)
    m.box(-.0135, .0135, -.0125, .0125, .835, .905, r=.004, mat=1)
    m.box(-.03, .03, -.0070, .0070, .850, .862, r=.002, mat=9, op=1)
    m.box(-.03, .03, -.0070, .0070, .876, .888, r=.002, mat=9, op=1)
    m.box(-.0130, .0130, -.098, -.050, .085, .165, r=.003, mat=1)                               # magazine
    # scope rail and rings
    rail(m, .016, .002, .212)
    for z in (.050, .190):
        m.box(-.0195, .0195, .026, .0835, z - .007, z + .007, r=.007, mat=1)
    # scope, along y = 0.060
    sy = .060
    m.cyl([0, sy, -.020], [0, sy, .300], .0150, mat=1)
    m.cyl([0, sy, -.062], [0, sy, -.018], .0215, .0150, mat=1, rd=.001)
    m.cyl([0, sy, -.118], [0, sy, -.060], .0220, mat=1, rd=.003)
    m.cyl([0, sy, -.130], [0, sy, -.106], .0175, mat=6, op=1)
    m.cyl([0, sy, .236], [0, sy, .302], .0150, .0272, mat=1, rd=.001)
    m.cyl([0, sy, .300], [0, sy, .372], .0275, mat=1, rd=.003)
    m.box(-.0165, .0165, sy - .0165, sy + .0165, .112, .158, r=.005, mat=1)                     # turret saddle
    m.cyl([0, sy + .014, .135], [0, sy + .040, .135], .0130, mat=1, rd=.002)
    m.cyl([0, sy + .037, .135], [0, sy + .042, .135], .0105, mat=2, rd=.001)
    m.cyl([-.014, sy, .135], [-.040, sy, .135], .0130, mat=1, rd=.002)
    m.cyl([.014, sy, .135], [.038, sy, .135], .0130, mat=1, rd=.002)
    # bipod, folded forward under the fore-end
    m.box(-.0140, .0140, -.062, -.046, .400, .440, r=.003, mat=1)
    m.cap([-.0170, -.060, .430], [-.0230, -.066, .640], .0062, mat=1)
    m.cap([.0170, -.060, .430], [.0230, -.066, .640], .0062, mat=1)
    hand_on_grip(m, -0.034, -0.006, 26)
    support_hand(m, -0.052, 0.300, 0.0245)
    return m, (0, 0, .905)

MODELS = {'pistol': pistol, 'rifle': rifle, 'sniper': sniper, 'pistol_ads': pistol, 'rifle_ads': lambda: rifle(ads=True)}
POSES = {
    'pistol': (0.115, -0.092, 0.225, -5.0, 4.0),
    'rifle': (0.190, -0.150, 0.275, -7.0, 4.0),
    'sniper': (0.190, -0.165, 0.300, -7.0, 4.0),
    # Aiming down the sights: the gun is dead centre, with the eye on the line of the sights.
    'pistol_ads': (0.0, -0.0318, 0.175, 0.0, 0.0),
    'rifle_ads': (0.0, -0.069, 0.008, 0.0, 0.0),
}
