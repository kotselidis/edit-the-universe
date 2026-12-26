package demo.universe;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.TornadoExecutionResult;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** A million stars, and the law that they obey right now. One thread draws; another one prepares the next law meanwhile. */
@ApplicationScoped
public class Universe {

    static final float SOFT = 0.16f; // so that nobody meets at distance zero
    static final int WIDTH = 1280;
    static final int HEIGHT = 720;
    static final int HEAVIES = 1024; // they pull; the other stars only follow
    static final int FIRST_HEAVIES = 704; // of the first galaxy
    private static final double FAR = 30; // where the second galaxy comes from
    private static final int TEAM = 64;
    private static final Logger LOG = Logger.getLogger("Universe");

    /** Where somebody looks from. @param side how far the middle is to the right of the middle of the page, 0 to 0.5 */
    record Look(float yaw, float pitch, float distance, float side, boolean camera) {
    }

    /** A law with all its kernels, ready to take over. */
    private record World(String text, Law law, TornadoExecutionPlan plan) {
    }

    @ConfigProperty(name = "quarkus.http.port")
    int port;
    @ConfigProperty(name = "universe.stars")
    int count;

    private final ExecutorService gpu = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("gpu").factory());
    private final ExecutorService laws = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("laws").factory());
    private FloatArray newStars; // both galaxies as they begin, each around its own middle
    private FloatArray newSpeeds;
    private volatile boolean both; // the second galaxy is here
    private float glow; // its light
    private FloatArray stars;
    private FloatArray speeds;
    private final FloatArray heavy = new FloatArray(4 * HEAVIES);
    private final FloatArray middle = new FloatArray(4);
    private final FloatArray view = new FloatArray(Eye.VIEW);
    private final IntArray light = new IntArray(Eye.LAYERS * WIDTH * HEIGHT);
    private final FloatArray small = new FloatArray(Eye.LAYERS * WIDTH / Eye.SMALL * HEIGHT / Eye.SMALL);
    private final FloatArray blurred = new FloatArray(Eye.LAYERS * WIDTH / Eye.SMALL * HEIGHT / Eye.SMALL);
    private final IntArray camera = new IntArray(Eye.CAMERA_WIDTH * Eye.CAMERA_HEIGHT);
    private final IntArray picture = new IntArray(WIDTH * HEIGHT);
    private World world;
    private int plans;
    private volatile long last;
    private float time;
    private float since; // when the law began
    private volatile String text = Law.FIRST;
    private volatile boolean shared; // a language model needs the GPU too
    private float hole; // grows and shrinks slowly to the size in the law
    private volatile boolean ready;
    private volatile String problem = "";

    void start(@Observes StartupEvent event) {
        laws.submit(() -> {
            try {
                long begin = System.nanoTime();
                int lights = firstOfSecond();
                newStars = new FloatArray(4 * count);
                newSpeeds = new FloatArray(4 * count);
                new Galaxy(new int[] {0, FIRST_HEAVIES}, new int[] {HEAVIES, lights}, 1, 2.71, 0, 0, 7).fill(newStars, newSpeeds, new double[3], new double[3]);
                new Galaxy(new int[] {FIRST_HEAVIES, HEAVIES}, new int[] {lights, count}, 0.72, 1.35, -0.6, 0.16, 11).fill(newStars, newSpeeds, new double[3], new double[3]);
                stars = new FloatArray(4 * count);
                speeds = new FloatArray(4 * count);
                begin();
                world = prepare(Law.FIRST);
                gpu.submit(() -> draw(new Look(0, 1, 24, 0, false), 0)).get();
                for (int i = 0; i < 3; i++) { // so that the first law that somebody types is as fast as the later ones
                    take(prepare(Law.FIRST), () -> { });
                }
                ready = true;
                LOG.infof("Ready in %.1f s: %,d stars", (System.nanoTime() - begin) / 1e9, count);
                System.out.printf("%nOpen http://localhost:%d in your browser%n%n", port);
            } catch (Throwable t) {
                problem = String.valueOf(t.getMessage());
                LOG.error("The universe did not start", t);
            }
        });
    }

    boolean ready() {
        return ready;
    }

    String problem() {
        return problem;
    }

    /** Stars that are here right now. */
    int count() {
        return both ? count : firstOfSecond();
    }

    /** The text in force. */
    String law() {
        return text;
    }

    /** @param shared true for no more pictures than a screen shows, so that there is time for something else on the GPU */
    void share(boolean shared) {
        this.shared = shared;
    }

    boolean both() {
        return both;
    }

    /** The first galaxy has two of three stars. */
    private int firstOfSecond() {
        return HEAVIES + (count - HEAVIES) * 2 / 3;
    }

    /** Puts a new law into force while the stars go on. @return milliseconds from the text to the first picture under the new law */
    double change(String text) throws Exception {
        long begin = System.nanoTime();
        try {
            return laws.submit(() -> {
                take(prepare(text), this::now);
                this.text = text;
                return (System.nanoTime() - begin) / 1e6;
            }).get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof Law.Broken broken) {
                throw broken;
            }
            LOG.warn("A law did not reach the GPU", e.getCause());
            throw new Law.Broken("The GPU cannot run this law");
        }
    }

    /** From here on, a law counts its seconds. */
    private void now() {
        since = time;
        view.set(25, 0);
    }

    /** The first galaxy again, under the first law. */
    void again() throws Exception {
        laws.submit(() -> {
            var next = prepare(Law.FIRST);
            gpu.submit(() -> {
                close(world);
                begin();
                world = next;
                text = Law.FIRST;
                now();
                hole = 0;
                return null;
            }).get();
            return null;
        }).get();
    }

    /** The first galaxy, alone. */
    private void begin() {
        MemorySegment.copy(newStars.getSegment(), 0, stars.getSegment(), 0, newStars.getSegment().byteSize());
        MemorySegment.copy(newSpeeds.getSegment(), 0, speeds.getSegment(), 0, newSpeeds.getSegment().byteSize());
        middle.init(0f);
        both = false;
        glow = 0;
    }

    /** Sends the second galaxy towards the first one, from behind the right edge of what the page shows. @return false if it is here already */
    boolean collide() throws Exception {
        return laws.submit(() -> {
            if (both) {
                return false;
            }
            take(prepare(world.text), () -> {
                double x = 0.8 * view.get(3) + 0.6 * view.get(9);
                double y = 0.8 * view.get(4) + 0.6 * view.get(10);
                double n = Math.hypot(x, y);
                x /= n;
                y /= n;
                // too slow to get away again, and in the direction in which the stars of the first one turn
                double in = -0.36;
                double around = 0.17;
                double[] at = {stars.get(0) + FAR * x, stars.get(1) + FAR * y, stars.get(2) + 5};
                double[] speed = {speeds.get(0) + in * x - around * y, speeds.get(1) + in * y + around * x, speeds.get(2) - 0.08};
                for (int i = FIRST_HEAVIES; i < count; i = i + 1 == HEAVIES ? firstOfSecond() : i + 1) {
                    for (int k = 0; k < 3; k++) {
                        stars.set(4 * i + k, (float) (newStars.get(4 * i + k) + at[k]));
                        speeds.set(4 * i + k, (float) (newSpeeds.get(4 * i + k) + speed[k]));
                    }
                    stars.set(4 * i + 3, newStars.get(4 * i + 3));
                }
                both = true;
            });
            return true;
        }).get();
    }

    /** One picture. */
    byte[] frame(Look look) throws Exception {
        long early = 16 - (System.nanoTime() - last) / 1_000_000;
        if (shared && early > 0) {
            Thread.sleep(Math.min(early, 16));
        }
        return gpu.submit(() -> {
            long now = System.nanoTime();
            float seconds = last == 0 ? 0.016f : Math.min(0.04f, (now - last) / 1e9f);
            last = now;
            draw(look, seconds);
            return picture.getSegment().toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
        }).get();
    }

    /** What the camera saw, as RGBA. */
    void see(byte[] image) {
        if (image.length == 4 * camera.getSize()) {
            gpu.submit(() -> MemorySegment.copy(image, 0, camera.getSegment(), java.lang.foreign.ValueLayout.JAVA_BYTE, 0, image.length));
        }
    }

    private TornadoExecutionResult draw(Look look, float seconds) {
        time += seconds;
        glow = both ? Math.min(1, glow + seconds / 3) : 0;
        hole += (world.law.blackHole - hole) * Math.min(1, 2.5f * seconds);
        if (Math.abs(world.law.blackHole - hole) < 0.002f) {
            hole = world.law.blackHole;
        }
        double yaw = look.yaw;
        double pitch = Math.clamp(look.pitch, -1.5, 1.5);
        float distance = Math.clamp(look.distance, 6f, 60f);
        double[] to = {Math.cos(pitch) * Math.cos(yaw), Math.cos(pitch) * Math.sin(yaw), Math.sin(pitch)};
        double[] right = {-Math.sin(yaw), Math.cos(yaw), 0};
        double[] up = {-Math.sin(pitch) * Math.cos(yaw), -Math.sin(pitch) * Math.sin(yaw), Math.cos(pitch)};
        for (int i = 0; i < 3; i++) {
            view.set(i, (float) (distance * to[i]));
            view.set(3 + i, (float) right[i]);
            view.set(6 + i, (float) up[i]);
            view.set(9 + i, (float) -to[i]);
        }
        view.set(12, WIDTH * 0.95f);
        view.set(13, hole);
        view.set(14, time);
        view.set(15, seconds * 2.4f);
        view.set(25, time - since);
        view.set(16, 0.055f * 1_500_000f / count * (float) Math.pow(Math.max(1, distance / 25), 1.1)); // or it gets dark from far away
        view.set(17, look.camera ? 1 : 0);
        view.set(18, distance);
        view.set(19, WIDTH * (0.5f + Math.clamp(look.side, 0f, 0.4f)));
        view.set(20, both ? HEAVIES : FIRST_HEAVIES);
        view.set(21, count());
        view.set(22, glow);
        view.set(24, firstOfSecond());
        view.set(23, (float) (1 - Math.exp(-14 * seconds)));
        return world.plan.execute();
    }

    /** Compiles everything for a law, without touching the stars. */
    private World prepare(String text) throws Exception {
        var law = new Law(text);
        String name = "universe" + plans++;
        int smallWidth = WIDTH / Eye.SMALL;
        int smallHeight = HEIGHT / Eye.SMALL;
        var context = new KernelContext();
        var graph = new TaskGraph(name).transferToDevice(DataTransferMode.FIRST_EXECUTION, stars, speeds, middle, heavy, light, small, blurred)
                .transferToDevice(DataTransferMode.EVERY_EXECUTION, view, camera).task("gather", Eye::gather, context, stars, heavy, HEAVIES);
        law.addTo(graph, context, stars, speeds, heavy, view, count);
        graph.task("follow", Eye::follow, context, stars, middle, view).task("darken", Eye::darken, context, light, light.getSize()).task("shine", Eye::shine, context, stars, speeds, middle, view, light, count, WIDTH, HEIGHT)
                .task("shrink", Eye::shrink, context, light, small, WIDTH, smallWidth, smallHeight)
                .task("glow", Eye::glow, context, small, blurred, 0, smallWidth, smallHeight).task("glow2", Eye::glow, context, blurred, small, 1, smallWidth, smallHeight)
                .task("develop", Eye::develop, context, light, small, view, camera, picture, WIDTH, HEIGHT)
                .transferToHost(DataTransferMode.EVERY_EXECUTION, picture).transferToHost(DataTransferMode.UNDER_DEMAND, stars, speeds, middle);
        var grid = new GridScheduler();
        grid.addWorkerGrid(name + ".gather", threads(4 * HEAVIES));
        grid.addWorkerGrid(name + ".move", threads(count));
        grid.addWorkerGrid(name + ".follow", threads(3));
        grid.addWorkerGrid(name + ".darken", threads(light.getSize()));
        grid.addWorkerGrid(name + ".shine", threads(count));
        for (String task : new String[] {".shrink", ".glow", ".glow2"}) {
            grid.addWorkerGrid(name + task, threads(small.getSize()));
        }
        grid.addWorkerGrid(name + ".develop", threads(WIDTH * HEIGHT));
        var plan = new TornadoExecutionPlan(graph.snapshot()).withGridScheduler(grid);
        try {
            plan.withPreCompilation();
        } catch (RuntimeException e) {
            plan.close();
            throw e;
        }
        return new World(text, law, plan);
    }

    /** Hands the stars over to the next law, and draws once with it. @param between what else happens to them, while they are here */
    private void take(World next, Runnable between) throws Exception {
        gpu.submit(() -> {
            var done = world.plan.execute(); // one more step, to have a result that can be asked for the stars
            done.transferToHost(stars, speeds, middle);
            between.run();
            var old = world;
            world = next;
            world.plan.execute();
            close(old);
            return null;
        }).get();
    }

    private static void close(World old) throws Exception {
        old.plan.freeDeviceMemory();
        old.plan.close();
    }

    private static WorkerGrid1D threads(int needed) {
        var grid = new WorkerGrid1D((needed + TEAM - 1) / TEAM * TEAM);
        grid.setLocalWork(TEAM, 1, 1);
        return grid;
    }

    void stop(@Observes ShutdownEvent event) throws Exception {
        laws.shutdownNow();
        gpu.submit(() -> {
            if (world != null) {
                close(world);
            }
            return null;
        });
        gpu.shutdown();
        gpu.awaitTermination(5, TimeUnit.SECONDS);
    }
}
