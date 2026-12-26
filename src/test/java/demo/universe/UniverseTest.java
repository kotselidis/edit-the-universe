package demo.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uk.ac.manchester.tornado.api.GridScheduler;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.TornadoExecutionPlan;
import uk.ac.manchester.tornado.api.WorkerGrid1D;
import uk.ac.manchester.tornado.api.enums.DataTransferMode;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

class UniverseTest {

    @BeforeAll
    static void gpu() {
        Main.prepareGpu();
    }

    interface Pull {
        double at(double mass, double r);
    }

    private static String law(String gravity, String hole) {
        return "float gravity(float mass, float r) {\n    return " + gravity + ";\n}\nfloat blackHole() {\n    return " + hole + ";\n}\n";
    }

    @Test
    void theGpuObeysEveryLaw() throws Exception {
        obeys("mass / (r * r)", (m, r) -> m / (r * r));
        obeys("mass / (r * r * r)", (m, r) -> m / (r * r * r));
        obeys("-mass / r", (m, r) -> -m / r);
        obeys("r > 3 ? mass * sin(r) : 0.5 * mass", (m, r) -> r > 3 ? m * Math.sin(r) : 0.5 * m);
    }

    /** One step on the GPU, against the same step in plain Java. */
    private void obeys(String text, Pull pull) throws Exception {
        int count = 5000;
        int heavies = 1024;
        float dt = 0.1f;
        var stars = new FloatArray(4 * count);
        var speeds = new FloatArray(4 * count);
        new Galaxy(new int[] {0, heavies}, new int[] {heavies, count}, 1, 2.71, 0.3, 0, 1).fill(stars, speeds, new double[3], new double[] {0.1, 0, 0});
        var heavy = new FloatArray(4 * heavies);
        for (int i = 0; i < 4 * heavies; i++) {
            heavy.set(i, stars.get(i));
        }
        var view = new FloatArray(Eye.VIEW);
        view.set(15, dt);
        view.set(20, heavies);
        view.set(21, count - 100); // as if the last ones were not here yet
        double[] expected = new double[3 * count];
        for (int s = 0; s < count - 100; s++) {
            double[] a = new double[3];
            for (int i = 0; i < heavies; i++) {
                double[] d = new double[3];
                double r2 = Universe.SOFT;
                for (int k = 0; k < 3; k++) {
                    d[k] = heavy.get(4 * i + k) - stars.get(4 * s + k);
                    r2 += d[k] * d[k];
                }
                double r = Math.sqrt(r2);
                for (int k = 0; k < 3; k++) {
                    a[k] += d[k] * pull.at(heavy.get(4 * i + 3), r) / r;
                }
            }
            for (int k = 0; k < 3; k++) {
                expected[3 * s + k] = stars.get(4 * s + k) + dt * (speeds.get(4 * s + k) + dt * a[k]);
            }
        }
        float[] before = stars.toHeapArray();
        var graph = new TaskGraph("test").transferToDevice(DataTransferMode.EVERY_EXECUTION, stars, speeds, heavy, view);
        new Law(law(text, "0")).addTo(graph, new KernelContext(), stars, speeds, heavy, view, count);
        graph.transferToHost(DataTransferMode.EVERY_EXECUTION, stars, speeds);
        var grid = new WorkerGrid1D((count + 63) / 64 * 64);
        grid.setLocalWork(64, 1, 1);
        try (var plan = new TornadoExecutionPlan(graph.snapshot())) {
            plan.withGridScheduler(new GridScheduler("test.move", grid)).execute();
        }
        for (int s = count - 100; s < count; s++) {
            for (int k = 0; k < 3; k++) {
                expected[3 * s + k] = before[4 * s + k];
            }
        }
        for (int s = 0; s < count; s++) {
            for (int k = 0; k < 3; k++) {
                assertEquals(expected[3 * s + k], stars.get(4 * s + k), 2e-4, text + ", star " + s);
            }
        }
    }

    @Test
    void readsTheBlackHole() throws Exception {
        assertEquals(0.5f, new Law(law("mass", "0.5")).blackHole);
        assertEquals(2f, new Law(law("mass", "1000")).blackHole);
        assertEquals(0f, new Law(law("mass", "-1")).blackHole);
        assertEquals(0f, new Law(law("mass", "0.0 / 0")).blackHole);
        assertThrows(Law.Broken.class, () -> new Law("float gravity(float m, float r) { return m; } float blackHole() { return blackHole(); }"));
    }

    @Test
    void saysWhereTheMistakeIs() {
        assertTrue(message(law("mass / (r * )", "0")).startsWith("Line 2: "), message(law("mass / (r * )", "0")));
        assertTrue(message(law("mass", "nothing")).startsWith("Line 5: "), message(law("mass", "nothing")));
        assertTrue(message("float gravity(float mass, float r) { return mass; }").contains("both"), message("float gravity(float mass, float r) { return mass; }"));
        assertTrue(message("").contains("both"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"System.exit(0)", "mass; } static { Runtime.getRuntime().halt(1); } float x() { return 0", "x1.getClass()", "\"\".length()", "mass /* \\u002e */", "\\u0053ystem",
            "'a'", "mass; } @Deprecated float y() { return 1", "mass; } float z() { while (true) {} ", "new int[9][0]", "java.lang.Math.abs(1)", "0.5f.hashCode()", "1. .hashCode()"})
    void onlyArithmeticGetsThrough(String text) {
        assertThrows(Law.Broken.class, () -> new Law(law(text, "0")));
    }

    @Test
    void addsTheLetterThatJavaWants() throws Exception {
        assertEquals("0.5f * r + 2 - .1f + 1e3f - 3f /* 0.5 */", Law.check("0.5 * r + 2 - .1 + 1e3 - 3f /* 0.5 */"));
    }

    @Test
    void aLawMayKnowTheTime() throws Exception {
        new Law("float gravity(float mass, float r, float time) {\n return sin(time) * mass;\n}\nfloat blackHole() { return 0; }");
        assertTrue(message("float gravity(float mass) { return mass; } float blackHole() { return 0; }").contains("both"));
    }

    @Test
    void theModelAlwaysSeesTheTime() {
        assertTrue(Wisher.withTime(Law.FIRST).contains("float gravity(float mass, float r, float time) {"));
        assertEquals(Wisher.withTime(Law.FIRST), Wisher.withTime(Wisher.withTime(Law.FIRST)));
    }

    @Test
    void takesTheLawOutOfWhatTheModelSays() throws Exception {
        String said = "```java\npublic static float gravity(float mass, float r, float time) {\n    return (float) Math.sin(time) * mass;\n}\n\nfloat blackHole() {\n    return 0.2;\n}\n```";
        assertEquals("float gravity(float mass, float r, float time) {\n    return sin(time) * mass;\n}\n\nfloat blackHole() {\n    return 0.2;\n}\n", Wisher.clean(said));
        assertEquals(0.2f, new Law(Wisher.clean(said)).blackHole);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/a b/c.gguf", " /a b/c.gguf ", "'/a b/c.gguf'", "\"/a b/c.gguf\"", "/a\\ b/c.gguf"})
    void findsAModelHoweverItsPathWasPasted(String text) {
        assertEquals("/a b/c.gguf", Wisher.path(text).toString());
        assertEquals(System.getProperty("user.home") + "/c.gguf", Wisher.path("~/c.gguf").toString());
    }

    @Test
    void onlyOurPageGetsIn() {
        assertTrue(Door.ours("http://localhost:8120", 8120));
        for (String other : new String[] {null, "", "null", "http://localhost:9999", "https://example.com", "http://localhost.example.com:8120", "http://example.com:8120", "http://localhost:8120@example.com"}) {
            assertFalse(Door.ours(other, 8120), other);
        }
    }

    private static String message(String text) {
        return assertThrows(Law.Broken.class, () -> new Law(text)).getMessage();
    }
}
