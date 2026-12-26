package demo.universe;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * The kernels that draw. Stars leave light in two layers, in front of the black hole and behind it. Then every pixel sends
 * a ray along the bent space around the hole, to see which part of the layer behind arrives there.
 * View: 0 eye, 3 right, 6 up, 9 ahead, 12 focal length, 13 radius of the hole, 14 time, 15 time step, 16 exposure, 17 camera on, 18 distance, 19 middle,
 * 20 heavy bodies, 21 stars, 22 light of the second galaxy, 23 how fast the eye follows the first one,
 * 24 number of the first star that belongs to the second, 25 seconds since the law began.
 */
final class Eye {

    static final int VIEW = 26;
    static final int LAYERS = 6; // red, green, blue behind the hole, and in front of it
    static final int SMALL = 4; // the glow is made at a quarter of the size
    static final float BEHIND = 6f; // how far behind the hole the picture is that gets bent
    static final int CAMERA_WIDTH = 640;
    static final int CAMERA_HEIGHT = 360;
    private static final int GLOW = 14;

    private Eye() {
    }

    static void gather(KernelContext gpu, FloatArray stars, FloatArray heavy, int heavies) {
        int id = gpu.globalIdx;
        if (id < 4 * heavies) {
            heavy.set(id, stars.get(id));
        }
    }

    /** The middle of the picture goes with the heart of the first galaxy, but does not shake with it. */
    static void follow(KernelContext gpu, FloatArray stars, FloatArray middle, FloatArray view) {
        int id = gpu.globalIdx;
        if (id < 3) {
            float now = middle.get(id);
            float to = stars.get(id);
            middle.set(id, now + (to - now) * view.get(23));
        }
    }

    static void darken(KernelContext gpu, IntArray light, int size) {
        int id = gpu.globalIdx;
        if (id < size) {
            light.set(id, 0);
        }
    }

    /** Spreads the light of a star over the four pixels around it. */
    static void shine(KernelContext gpu, FloatArray stars, FloatArray speeds, FloatArray middle, FloatArray view, IntArray light, int count, int width, int height) {
        int id = gpu.globalIdx;
        if (id < count && id < (int) view.get(21)) {
            float color = speeds.get(4 * id + 3);
            float mx = stars.get(4 * id) - middle.get(0);
            float my = stars.get(4 * id + 1) - middle.get(1);
            float mz = stars.get(4 * id + 2) - middle.get(2);
            float x = mx - view.get(0);
            float y = my - view.get(1);
            float z = mz - view.get(2);
            float depth = x * view.get(9) + y * view.get(10) + z * view.get(11);
            float cleared = 4.5f * view.get(13); // so close to the hole there is only gas
            if (color >= 0f && depth > 0.3f && mx * mx + my * my + mz * mz >= cleared * cleared) {
                float px = (x * view.get(3) + y * view.get(4) + z * view.get(5)) / depth * view.get(12) + view.get(19) - 0.5f;
                float py = height * 0.5f - (x * view.get(6) + y * view.get(7) + z * view.get(8)) / depth * view.get(12) - 0.5f;
                if (px > 0f && py > 0f && px < width - 2f && py < height - 2f) {
                    int left = (int) px;
                    int top = (int) py;
                    float fx = px - left;
                    float fy = py - top;
                    int lottery = (id * 1103515245 + 12345) >>> 16 & 1023;
                    float power = lottery < 4 ? 14f : (lottery < 60 ? 3.2f : 0.55f);
                    float near = TornadoMath.min(520f / (depth * depth), 30f);
                    float red;
                    float green;
                    float blue;
                    if (color > 1.5f) {
                        power = 4f;
                        red = 1f;
                        green = 0.22f;
                        blue = 0.42f;
                    } else {
                        float warm = 1f - color;
                        red = 0.42f + 0.62f * warm;
                        green = 0.62f + 0.12f * warm - 0.25f * warm * warm;
                        blue = 1.1f - 0.92f * warm;
                    }
                    float whole = 256f * power * near;
                    if (id >= (int) view.get(24) || (id >= Universe.FIRST_HEAVIES && id < Universe.HEAVIES)) {
                        whole = whole * view.get(22);
                    }
                    int layer = depth < view.get(18) ? 3 : 0;
                    int at = LAYERS * (top * width + left) + layer;
                    float a = whole * (1f - fx) * (1f - fy);
                    float b = whole * fx * (1f - fy);
                    float c = whole * (1f - fx) * fy;
                    float d = whole * fx * fy;
                    int below = at + LAYERS * width;
                    gpu.atomicAdd(light, at, (int) (a * red));
                    gpu.atomicAdd(light, at + 1, (int) (a * green));
                    gpu.atomicAdd(light, at + 2, (int) (a * blue));
                    gpu.atomicAdd(light, at + 6, (int) (b * red));
                    gpu.atomicAdd(light, at + 7, (int) (b * green));
                    gpu.atomicAdd(light, at + 8, (int) (b * blue));
                    gpu.atomicAdd(light, below, (int) (c * red));
                    gpu.atomicAdd(light, below + 1, (int) (c * green));
                    gpu.atomicAdd(light, below + 2, (int) (c * blue));
                    gpu.atomicAdd(light, below + 6, (int) (d * red));
                    gpu.atomicAdd(light, below + 7, (int) (d * green));
                    gpu.atomicAdd(light, below + 8, (int) (d * blue));
                }
            }
        }
    }

    /** The picture at a quarter of the size, one value for each thread. */
    static void shrink(KernelContext gpu, IntArray light, FloatArray small, int width, int smallWidth, int smallHeight) {
        int id = gpu.globalIdx;
        if (id < LAYERS * smallWidth * smallHeight) {
            int pixel = id / LAYERS;
            int layer = id - pixel * LAYERS;
            int y = pixel / smallWidth;
            int x = pixel - y * smallWidth;
            float sum = 0f;
            for (int dy = 0; dy < SMALL; dy++) {
                for (int dx = 0; dx < SMALL; dx++) {
                    sum += light.get(LAYERS * ((y * SMALL + dy) * width + x * SMALL + dx) + layer);
                }
            }
            small.set(id, sum / (256f * SMALL * SMALL));
        }
    }

    /** Blurs in one direction: step 1 along a line, or a whole line for down. */
    static void glow(KernelContext gpu, FloatArray from, FloatArray to, int down, int smallWidth, int smallHeight) {
        int id = gpu.globalIdx;
        if (id < LAYERS * smallWidth * smallHeight) {
            int pixel = id / LAYERS;
            int layer = id - pixel * LAYERS;
            int y = pixel / smallWidth;
            int x = pixel - y * smallWidth;
            float sum = 0f;
            float all = 0f;
            for (int i = -GLOW; i <= GLOW; i++) {
                int px = down == 0 ? x + i : x;
                int py = down == 0 ? y : y + i;
                float weight = 1f / (1f + 0.35f * i * i) + 0.05f;
                all += weight;
                if (px >= 0 && px < smallWidth && py >= 0 && py < smallHeight) {
                    sum += weight * from.get(LAYERS * (py * smallWidth + px) + layer);
                }
            }
            to.set(id, sum / all);
        }
    }

    static float hash(int x, int y, int z) {
        int h = x * 374761393 + y * 668265263 + z * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        return ((h ^ (h >>> 16)) & 0xffff) / 65536f;
    }

    /** Smooth noise that repeats after wrap cells in x. */
    static float noise(float x, float y, int wrap, int seed) {
        int ix = (int) TornadoMath.floor(x);
        int iy = (int) TornadoMath.floor(y);
        float fx = x - ix;
        float fy = y - iy;
        fx = fx * fx * (3f - 2f * fx);
        fy = fy * fy * (3f - 2f * fy);
        int x0 = ((ix % wrap) + wrap) % wrap;
        int x1 = (x0 + 1) % wrap;
        float top = hash(x0, iy, seed) * (1f - fx) + hash(x1, iy, seed) * fx;
        float bottom = hash(x0, iy + 1, seed) * (1f - fx) + hash(x1, iy + 1, seed) * fx;
        return top * (1f - fy) + bottom * fy;
    }

    /** Light of a layer at a place between the pixels, with its glow. */
    static float seen(IntArray light, FloatArray small, float x, float y, int layer, int width, int height) {
        if (!(x >= -0.5f && y >= -0.5f && x <= width - 0.5f && y <= height - 0.5f)) {
            return 0f;
        }
        x = TornadoMath.max(1f, TornadoMath.min(x, width - 3.01f)); // the outermost pixels get no stars
        y = TornadoMath.max(1f, TornadoMath.min(y, height - 3.01f));
        int left = (int) x;
        int top = (int) y;
        float fx = x - left;
        float fy = y - top;
        int at = LAYERS * (top * width + left) + layer;
        int below = at + LAYERS * width;
        float sharp = (light.get(at) * (1f - fx) * (1f - fy) + light.get(at + LAYERS) * fx * (1f - fy) + light.get(below) * (1f - fx) * fy + light.get(below + LAYERS) * fx * fy) / 256f;
        int smallWidth = width / SMALL;
        int smallHeight = height / SMALL;
        float sx = TornadoMath.max(0f, TornadoMath.min(x / SMALL - 0.5f, smallWidth - 1.01f));
        float sy = TornadoMath.max(0f, TornadoMath.min(y / SMALL - 0.5f, smallHeight - 1.01f));
        int sl = (int) sx;
        int st = (int) sy;
        float gx = sx - sl;
        float gy = sy - st;
        int s = LAYERS * (st * smallWidth + sl) + layer;
        int sb = s + LAYERS * smallWidth;
        float soft = small.get(s) * (1f - gx) * (1f - gy) + small.get(s + LAYERS) * gx * (1f - gy) + small.get(sb) * (1f - gx) * gy + small.get(sb + LAYERS) * gx * gy;
        return sharp + 0.55f * soft;
    }

    /** Follows the light of each pixel backwards through space, and develops the picture. */
    static void develop(KernelContext gpu, IntArray light, FloatArray small, FloatArray view, IntArray camera, IntArray picture, int width, int height) {
        int id = gpu.globalIdx;
        if (id < width * height) {
            int y = id / width;
            int x = id - y * width;
            float sx = (x + 0.5f - view.get(19)) / view.get(12);
            float sy = (height * 0.5f - y - 0.5f) / view.get(12);
            float vx = view.get(9) + view.get(3) * sx + view.get(6) * sy;
            float vy = view.get(10) + view.get(4) * sx + view.get(7) * sy;
            float vz = view.get(11) + view.get(5) * sx + view.get(8) * sy;
            float n = 1f / TornadoMath.sqrt(vx * vx + vy * vy + vz * vz);
            vx = vx * n;
            vy = vy * n;
            vz = vz * n;
            float hole = view.get(13);
            float distance = view.get(18);
            float behind = TornadoMath.max(BEHIND, 10f * hole); // and never inside of the gas
            float fromX = x;
            float fromY = y;
            float red = 0f;
            float green = 0f;
            float blue = 0f;
            float clear = 1f; // how much the disc around the hole lets through
            float open = 1f; // 0 if the ray fell into the hole
            float layer = 1f; // 0 if it was thrown back, and never reached the picture behind
            if (hole > 0.001f) {
                float px = view.get(0);
                float py = view.get(1);
                float pz = view.get(2);
                float cx = py * vz - pz * vy;
                float cy = pz * vx - px * vz;
                float cz = px * vy - py * vx;
                float turn = cx * cx + cy * cy + cz * cz;
                int going = 1;
                for (int i = 0; i < 260; i++) {
                    if (going == 1) {
                        float r2 = px * px + py * py + pz * pz;
                        float r = TornadoMath.sqrt(r2);
                        float step = 0.05f * r;
                        float pull = -0.75f * hole * turn / (r2 * r2 * r) * step; // half before the step, half after it
                        vx += px * pull;
                        vy += py * pull;
                        vz += pz * pull;
                        float nx = px + vx * step;
                        float ny = py + vy * step;
                        float nz = pz + vz * step;
                        float n2 = nx * nx + ny * ny + nz * nz;
                        pull = -0.75f * hole * turn / (n2 * n2 * TornadoMath.sqrt(n2)) * step;
                        vx += nx * pull;
                        vy += ny * pull;
                        vz += nz * pull;
                        if (pz * nz < 0f) { // through the disc of hot gas
                            float t = pz / (pz - nz);
                            float qx = px + (nx - px) * t;
                            float qy = py + (ny - py) * t;
                            float q = TornadoMath.sqrt(qx * qx + qy * qy) / hole;
                            if (q > 2.4f && q < 9f) {
                                float speed = TornadoMath.sqrt(0.5f / (q - 1f));
                                float angle = TornadoMath.atan2(qy, qx) / 6.2831853f + 1f;
                                float round = angle - view.get(14) * 0.55f * speed / q;
                                float grain = 0.55f * noise(round * 14f + q * 1.1f, q * 2.6f, 14, 7) + 0.45f * noise(round * 34f + q * 2f, q * 6f, 34, 3);
                                float edge = TornadoMath.min(1f, (q - 2.4f) * 2f) * TornadoMath.min(1f, (9f - q) * 0.4f);
                                float thick = edge * TornadoMath.min(1f, 0.25f + 1.25f * grain);
                                float towards = (qy * vx - qx * vy) / (q * hole) * speed; // gas that comes to us is brighter
                                float boost = 1f / (1f - 0.85f * towards);
                                boost = boost * boost * boost;
                                float hot = 3.4f / q;
                                float bright = clear * thick * boost * (0.35f + 1.3f * grain) * hot * hot * 1.5f;
                                red += bright * 1.5f;
                                green += bright * (0.42f + 0.30f * hot);
                                blue += bright * (0.05f + 0.33f * hot * hot);
                                clear = clear * (1f - 0.82f * thick);
                            }
                        }
                        px = nx;
                        py = ny;
                        pz = nz;
                        float away = (px - view.get(0)) * view.get(9) + (py - view.get(1)) * view.get(10) + (pz - view.get(2)) * view.get(11);
                        if (r < hole) {
                            open = 0f;
                            going = 0;
                        } else if (away > distance + behind) {
                            going = 0;
                        } else if (r > 2.5f * distance + behind) {
                            layer = 0f;
                            going = 0;
                        }
                    }
                }
                if (going == 1) {
                    open = 0f; // round and round
                }
                float bx = px - view.get(0);
                float by = py - view.get(1);
                float bz = pz - view.get(2);
                float ahead = bx * view.get(9) + by * view.get(10) + bz * view.get(11);
                float back = (ahead - distance - behind) / TornadoMath.max(0.05f, vx * view.get(9) + vy * view.get(10) + vz * view.get(11));
                bx = bx - vx * back * layer;
                by = by - vy * back * layer;
                bz = bz - vz * back * layer;
                ahead = TornadoMath.max(0.1f, bx * view.get(9) + by * view.get(10) + bz * view.get(11));
                fromX = (bx * view.get(3) + by * view.get(4) + bz * view.get(5)) / ahead * view.get(12) + view.get(19) - 0.5f;
                fromY = height * 0.5f - (bx * view.get(6) + by * view.get(7) + bz * view.get(8)) / ahead * view.get(12) - 0.5f;
            }
            float through = clear * open;
            if (through > 0f) {
                if (view.get(17) > 0.5f) { // whoever sits in front of the computer, far behind the galaxy
                    float u = (fromX - view.get(19)) / width + 0.5f;
                    float v = fromY / height;
                    u = TornadoMath.abs(u - 2f * TornadoMath.floor(u * 0.5f + 0.5f)); // outside of the picture it goes on in a mirror
                    v = TornadoMath.abs(v - 2f * TornadoMath.floor(v * 0.5f + 0.5f));
                    int cu = TornadoMath.min(CAMERA_WIDTH - 1, (int) ((1f - u) * CAMERA_WIDTH));
                    int cv = TornadoMath.min(CAMERA_HEIGHT - 1, (int) (v * CAMERA_HEIGHT));
                    int c = camera.get(cv * CAMERA_WIDTH + cu);
                    float cr = (c & 255) / 255f;
                    float cg = (c >> 8 & 255) / 255f;
                    float cb = (c >> 16 & 255) / 255f;
                    red += through * layer * cr * cr * 0.9f;
                    green += through * layer * cg * cg * 0.9f;
                    blue += through * layer * cb * cb * 0.9f;
                } else { // stars too far away to feel anything
                    float m = 70f / TornadoMath.sqrt(vx * vx + vy * vy + vz * vz);
                    float gx = vx * m;
                    float gy = vy * m;
                    float gz = vz * m;
                    int ix = (int) TornadoMath.floor(gx);
                    int iy = (int) TornadoMath.floor(gy);
                    int iz = (int) TornadoMath.floor(gz);
                    float lucky = hash(ix, iy, iz);
                    if (lucky > 0.93f) {
                        float dx = gx - ix - 0.35f - 0.3f * hash(ix, iy, iz + 991);
                        float dy = gy - iy - 0.35f - 0.3f * hash(ix, iy, iz + 1777);
                        float dz = gz - iz - 0.35f - 0.3f * hash(ix, iy, iz + 2741);
                        float star = TornadoMath.exp(-(dx * dx + dy * dy + dz * dz) * 420f) * (lucky - 0.93f) * 30f * through;
                        red += star;
                        green += star * 0.95f;
                        blue += star * 1.1f;
                    }
                }
                float share = through * layer * view.get(16);
                red += share * seen(light, small, fromX, fromY, 0, width, height);
                green += share * seen(light, small, fromX, fromY, 1, width, height);
                blue += share * seen(light, small, fromX, fromY, 2, width, height);
            }
            red += view.get(16) * seen(light, small, x, y, 3, width, height);
            green += view.get(16) * seen(light, small, x, y, 4, width, height);
            blue += view.get(16) * seen(light, small, x, y, 5, width, height);
            float grey = 0.3f * red + 0.55f * green + 0.15f * blue;
            red = TornadoMath.max(0f, grey + (red - grey) * 1.45f);
            green = TornadoMath.max(0f, grey + (green - grey) * 1.45f);
            blue = TornadoMath.max(0f, grey + (blue - grey) * 1.45f);
            // very bright light turns white, as on film
            float over = TornadoMath.max(0f, TornadoMath.max(red, TornadoMath.max(green, blue)) - 1.2f) * 0.18f;
            red = TornadoMath.sqrt(1f - TornadoMath.exp(-1.15f * (red + over)));
            green = TornadoMath.sqrt(1f - TornadoMath.exp(-1.15f * (green + over)));
            blue = TornadoMath.sqrt(1f - TornadoMath.exp(-1.15f * (blue + over)));
            float grain = (hash(x, y, 5) - 0.5f) * 0.008f; // or dark parts would show steps
            int r8 = (int) (255f * TornadoMath.max(0f, TornadoMath.min(1f, red + grain)));
            int g8 = (int) (255f * TornadoMath.max(0f, TornadoMath.min(1f, green + grain)));
            int b8 = (int) (255f * TornadoMath.max(0f, TornadoMath.min(1f, blue + grain)));
            picture.set(id, 0xff000000 | b8 << 16 | g8 << 8 | r8);
        }
    }
}
