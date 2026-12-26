package demo.universe;

import java.util.SplittableRandom;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/**
 * A young spiral galaxy that would turn for a long time, if nobody touched the law of gravity.
 *
 * @param heavies numbers of the bodies that pull, from and to @param lights numbers of the stars that only follow
 * @param size 1 is the big one @param mass of all of it, the big one has 2.71 @param tilt of its disc, in radians @param blue how much younger its stars look
 */
record Galaxy(int[] heavies, int[] lights, double size, double mass, double tilt, double blue, long seed) {

    private static final double HALO = 0.625; // so many of the heavy bodies are dark, all around
    private static final double MIDDLE_MASS = 0.13; // of the whole; the first heavy body
    private static final double HALO_MASS = 0.81;
    private static final int RINGS = 128;
    private static final double EDGE = 16;

    /** @param stars x, y, z, mass @param speeds x, y, z, color: below 0 dark, 0 red to 1 blue, 2 a nebula @param at where its middle is @param speed of the middle */
    void fill(FloatArray stars, FloatArray speeds, double[] at, double[] speed) {
        var random = new SplittableRandom(seed);
        int all = heavies[1] - heavies[0];
        int dark = (int) (HALO * all);
        double[] weights = new double[all];
        double[][] places = new double[all][];
        for (int i = 0; i < all; i++) {
            boolean halo = i > 0 && i <= dark;
            places[i] = i == 0 ? new double[] {0, 0, 0, -1} : halo ? halo(random) : disc(random);
            weights[i] = mass * (i == 0 ? MIDDLE_MASS : halo ? HALO_MASS / dark : (1 - MIDDLE_MASS - HALO_MASS) / (all - dark - 1));
        }
        double[] round = circular(places, weights);
        for (int i = 0; i < all; i++) {
            put(stars, speeds, heavies[0] + i, places[i], weights[i], i > 0 && i <= dark, i == 0 ? new double[RINGS] : round, random, at, speed);
        }
        for (int i = lights[0]; i < lights[1]; i++) {
            boolean ball = random.nextDouble() < 0.14;
            put(stars, speeds, i, ball ? ball(random) : disc(random), 0, ball, round, random, at, speed);
        }
    }

    private double[] halo(SplittableRandom random) {
        return sphere(1.5 + 14 * Math.pow(random.nextDouble(), 0.8), 1, -1, random);
    }

    private double[] ball(SplittableRandom random) {
        return sphere(0.75 / Math.sqrt(Math.pow(0.0005 + 0.97 * random.nextDouble(), -2 / 3.0) - 1), 0.8, 0.18 * random.nextDouble(), random);
    }

    private double[] sphere(double r, double flatter, double color, SplittableRandom random) {
        double up = 2 * random.nextDouble() - 1;
        double turn = 2 * Math.PI * random.nextDouble();
        double flat = Math.sqrt(1 - up * up);
        return new double[] {size * r * flat * Math.cos(turn), size * r * flat * Math.sin(turn), size * flatter * r * up, color};
    }

    private double[] disc(SplittableRandom random) {
        double r;
        do {
            r = -2.9 * Math.log(random.nextDouble() * random.nextDouble());
        } while (r > 13);
        double turn = 2 * Math.PI * random.nextDouble();
        boolean arm = random.nextDouble() < 0.55;
        if (arm) {
            double side = random.nextDouble() < 0.78 ? 0 : 0.5; // two strong arms, and two weak ones between them
            turn = 2.6 * Math.log(r + 0.6) + Math.PI * (random.nextInt(2) + side) + 0.27 * random.nextGaussian();
        }
        double color = Math.clamp(0.22 + blue + 0.045 * r + (arm ? 0.38 : 0) + 0.12 * random.nextGaussian(), 0, 1);
        if (arm && r > 2 && random.nextDouble() < 0.035) {
            color = 2;
        }
        return new double[] {size * r * Math.cos(turn), size * r * Math.sin(turn), size * 0.10 * random.nextGaussian(), color};
    }

    /** Gives a star the speed that keeps it on its circle, tilts the galaxy, and moves it to its place. */
    private void put(FloatArray stars, FloatArray speeds, int i, double[] p, double weight, boolean anyWay, double[] round, SplittableRandom random, double[] at, double[] speed) {
        double x = p[0];
        double y = p[1];
        double z = p[2];
        double where = Math.min(Math.sqrt(x * x + y * y + z * z) / (size * EDGE) * RINGS, RINGS - 1.001);
        double v = round[(int) where] + (where - (int) where) * (round[(int) where + 1] - round[(int) where]);
        double vx;
        double vy;
        double vz;
        if (anyWay) { // round, but each in its own direction
            double a = random.nextGaussian();
            double b = random.nextGaussian();
            double c = random.nextGaussian();
            vx = y * c - z * b;
            vy = z * a - x * c;
            vz = x * b - y * a;
            double n = v / (Math.sqrt(vx * vx + vy * vy + vz * vz) + 1e-9);
            vx *= n;
            vy *= n;
            vz *= n;
        } else { // the disc turns together
            double flat = Math.sqrt(x * x + y * y) + 1e-9;
            vx = -y / flat * v + 0.06 * v * random.nextGaussian();
            vy = x / flat * v + 0.06 * v * random.nextGaussian();
            vz = 0.03 * v * random.nextGaussian();
        }
        double cos = Math.cos(tilt);
        double sin = Math.sin(tilt);
        set(stars, i, at[0] + x, at[1] + y * cos - z * sin, at[2] + y * sin + z * cos, weight);
        set(speeds, i, speed[0] + vx, speed[1] + vy * cos - vz * sin, speed[2] + vy * sin + vz * cos, p[3]);
    }

    /** The speed that keeps a star on a circle under Newton's law, for each distance from the middle. */
    private double[] circular(double[][] places, double[] weights) {
        double[] result = new double[RINGS];
        for (int ring = 0; ring < RINGS; ring++) {
            double r = Math.max(0.02, ring * size * EDGE / RINGS);
            double inward = 0;
            for (int side = 0; side < 32; side++) {
                double x = r * Math.cos(side * Math.PI / 16);
                double y = r * Math.sin(side * Math.PI / 16);
                for (int i = 0; i < places.length; i++) {
                    double dx = places[i][0] - x;
                    double dy = places[i][1] - y;
                    double dz = places[i][2];
                    double d2 = dx * dx + dy * dy + dz * dz + Universe.SOFT;
                    inward -= weights[i] / (d2 * Math.sqrt(d2)) * (dx * x + dy * y) / r;
                }
            }
            result[ring] = Math.sqrt(Math.max(0, inward / 32 * r));
        }
        return result;
    }

    private static void set(FloatArray to, int i, double x, double y, double z, double w) {
        to.set(4 * i, (float) x);
        to.set(4 * i + 1, (float) y);
        to.set(4 * i + 2, (float) z);
        to.set(4 * i + 3, (float) w);
    }
}
