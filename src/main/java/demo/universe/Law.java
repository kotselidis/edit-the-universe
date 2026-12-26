package demo.universe;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import javax.tools.DiagnosticCollector;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.TaskGraph;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/** The laws of physics, as somebody typed them: compiled by javac in memory, and then by TornadoVM for the GPU. */
final class Law {

    static final String FIRST = """
            /** How a mass pulls, at distance r. */
            float gravity(float mass, float r) {
                return mass / (r * r);
            }

            /** Size of the black hole. Try 0.5 */
            float blackHole() {
                return 0;
            }
            """;

    /** What is wrong with the text, in words for the page. */
    static final class Broken extends Exception {
        Broken(String message) {
            super(message);
        }
    }

    // the kernel around the text: every star feels every heavy body
    private static final String BEFORE = """
            import uk.ac.manchester.tornado.api.KernelContext;
            import uk.ac.manchester.tornado.api.TaskGraph;
            import uk.ac.manchester.tornado.api.math.TornadoMath;
            import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

            public final class NAME {
                static float sqrt(float x) { return TornadoMath.sqrt(x); }
                static float sin(float x) { return TornadoMath.sin(x); }
                static float cos(float x) { return TornadoMath.cos(x); }
                static float exp(float x) { return TornadoMath.exp(x); }
                static float abs(float x) { return TornadoMath.abs(x); }
                static float pow(float x, float y) { return TornadoMath.pow(x, y); }
                static float min(float x, float y) { return TornadoMath.min(x, y); }
                static float max(float x, float y) { return TornadoMath.max(x, y); }

                static void move(KernelContext gpu, FloatArray stars, FloatArray speeds, FloatArray heavy, FloatArray view, int count) {
                    int id = gpu.globalIdx;
                    if (id < count && id < (int) view.get(21)) {
                        int heavies = (int) view.get(20);
                        float dt = view.get(15);
                        float time = view.get(25);
                        float x = stars.get(4 * id);
                        float y = stars.get(4 * id + 1);
                        float z = stars.get(4 * id + 2);
                        float ax = 0f;
                        float ay = 0f;
                        float az = 0f;
                        for (int i = 0; i < heavies; i++) {
                            float dx = heavy.get(4 * i) - x;
                            float dy = heavy.get(4 * i + 1) - y;
                            float dz = heavy.get(4 * i + 2) - z;
                            float r = TornadoMath.sqrt(dx * dx + dy * dy + dz * dz + SOFT);
                            float pull = gravity(heavy.get(4 * i + 3), r, time) / r;
                            ax += dx * pull;
                            ay += dy * pull;
                            az += dz * pull;
                        }
                        float most = TornadoMath.abs(ax) + TornadoMath.abs(ay) + TornadoMath.abs(az);
                        float keep = most < 50f ? 1f : (most < 1.0e30f ? 50f / most : 0f); // also when the law divides by zero
                        if (!(keep > 0f)) {
                            ax = 0f;
                            ay = 0f;
                            az = 0f;
                        }
                        float vx = speeds.get(4 * id) + ax * keep * dt;
                        float vy = speeds.get(4 * id + 1) + ay * keep * dt;
                        float vz = speeds.get(4 * id + 2) + az * keep * dt;
                        float speed = TornadoMath.sqrt(vx * vx + vy * vy + vz * vz);
                        float slow = speed > 8f ? 8f / speed : 1f; // nothing is faster than light
                        vx = vx * slow;
                        vy = vy * slow;
                        vz = vz * slow;
                        speeds.set(4 * id, vx);
                        speeds.set(4 * id + 1, vy);
                        speeds.set(4 * id + 2, vz);
                        stars.set(4 * id, x + vx * dt);
                        stars.set(4 * id + 1, y + vy * dt);
                        stars.set(4 * id + 2, z + vz * dt);
                    }
                }

                public static void addTo(TaskGraph graph, KernelContext gpu, FloatArray stars, FloatArray speeds, FloatArray heavy, FloatArray view, int count) {
                    graph.task("move", NAME::move, gpu, stars, speeds, heavy, view, count);
                }

            """.replace("SOFT", Universe.SOFT + "f");

    private static final Pattern PIECES = Pattern.compile("(?<gap>\\s+|//[^\\n]*|/\\*[\\s\\S]*?\\*/)|(?<number>(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?[fF]?)|(?<word>[A-Za-z_]\\w*)|(?<sign>[-+*/%=<>!&|?:;,(){}^])");
    /** One kernel is started for a million stars, and nobody could stop it. And this is no place for more than arithmetic. */
    private static final Set<String> NOT_HERE = Set.of("for", "while", "do", "new", "class", "interface", "enum", "record", "import", "package", "static", "try",
            "throw", "throws", "synchronized", "native", "assert", "this", "super", "switch");
    private static final Pattern METHOD = Pattern.compile("\\bfloat(?=\\s+\\w+\\s*\\()");
    private static final String BOTH = "The universe needs both methods: float gravity(float mass, float r, float time) and float blackHole()";
    /** A law may do without the time. */
    private static final Pattern TIMELESS = Pattern.compile("\\bgravity\\s*\\(\\s*float\\s+\\w+\\s*,\\s*float\\s+\\w+\\s*\\)\\s*\\{");
    private static int made;

    private final Class<?> type;
    final float blackHole;

    /** Compiles the text. Nothing of it runs on the GPU yet. */
    Law(String text) throws Broken {
        String name;
        synchronized (Law.class) {
            name = "Law" + ++made;
        }
        String java = METHOD.matcher(check(text)).replaceAll("static float");
        if (TIMELESS.matcher(java).find()) {
            java = java.stripTrailing() + "\nstatic float gravity(float mass, float r, float time) { return gravity(mass, r); }";
        }
        type = compile(name, BEFORE.replace("NAME", name), java);
        try {
            type.getDeclaredMethod("gravity", float.class, float.class, float.class);
            Method hole = type.getDeclaredMethod("blackHole");
            hole.setAccessible(true);
            float size = (float) hole.invoke(null);
            blackHole = size > 0 ? Math.min(size, 2f) : 0; // also when it is not a number
        } catch (NoSuchMethodException e) {
            throw new Broken(BOTH);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new Broken("blackHole() does not give a number");
        }
    }

    void addTo(TaskGraph graph, KernelContext gpu, FloatArray stars, FloatArray speeds, FloatArray heavy, FloatArray view, int count) throws ReflectiveOperationException {
        type.getMethod("addTo", TaskGraph.class, KernelContext.class, FloatArray.class, FloatArray.class, FloatArray.class, FloatArray.class, int.class)
                .invoke(null, graph, gpu, stars, speeds, heavy, view, count);
    }

    /** Only arithmetic gets through: no dots except in numbers, so no other class can be reached. @return the text, with an f after 0.5 */
    static String check(String text) throws Broken {
        if (text.length() > 4000) {
            throw new Broken("That is too long for a law of physics");
        }
        var out = new StringBuilder();
        var piece = PIECES.matcher(text);
        int at = 0;
        while (at < text.length()) {
            if (!piece.region(at, text.length()).lookingAt()) {
                throw new Broken("Line " + line(text, at) + ": only arithmetic works here, without '" + text.charAt(at) + "'");
            }
            String s = piece.group();
            if (s.contains("\\")) {
                throw new Broken("Line " + line(text, at) + ": only arithmetic works here, without '\\'");
            }
            if (piece.group("word") != null && NOT_HERE.contains(s)) {
                throw new Broken("Line " + line(text, at) + ": '" + s + "' does not work here, only arithmetic");
            }
            out.append(s);
            if (piece.group("number") != null && s.matches(".*[.eE].*") && !s.toLowerCase(Locale.ROOT).endsWith("f")) {
                out.append('f');
            }
            at = piece.end();
        }
        return out.toString();
    }

    private static int line(String text, int at) {
        return 1 + (int) text.substring(0, at).chars().filter(c -> c == '\n').count();
    }

    private static Class<?> compile(String name, String before, String text) throws Broken {
        var javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) {
            throw new Broken("This Java has no compiler. Start the demo with a JDK");
        }
        var source = new SimpleJavaFileObject(URI.create("mem:///" + name + ".java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignore) {
                return before + text + "\n}\n";
            }
        };
        var bytes = new ByteArrayOutputStream();
        var problems = new DiagnosticCollector<JavaFileObject>();
        var files = new ForwardingJavaFileManager<JavaFileManager>(javac.getStandardFileManager(problems, null, null)) {
            @Override
            public JavaFileObject getJavaFileForOutput(Location where, String type, JavaFileObject.Kind kind, FileObject from) {
                return new SimpleJavaFileObject(URI.create("mem:///" + type + ".class"), kind) {
                    @Override
                    public OutputStream openOutputStream() {
                        return bytes;
                    }
                };
            }
        };
        String api;
        try {
            api = Path.of(FloatArray.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception e) {
            throw new Broken("TornadoVM's classes are not where javac can read them: " + e.getMessage());
        }
        boolean fine = javac.getTask(null, files, problems, List.of("-classpath", api, "-parameters", "-g", "-proc:none"), null, List.of(source)).call();
        if (!fine) {
            int first = line(before, before.length()) - 1;
            var error = problems.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).findFirst().orElseThrow();
            if (error.getLineNumber() <= first) { // the kernel did not find them
                throw new Broken(BOTH);
            }
            long line = Math.clamp(error.getLineNumber() - first, 1, Math.max(1, text.stripTrailing().lines().count()));
            throw new Broken("Line " + line + ": " + error.getMessage(Locale.ENGLISH).lines().findFirst().orElse("does not compile"));
        }
        byte[] made = bytes.toByteArray();
        try {
            return new ClassLoader(Law.class.getClassLoader()) {
                @Override
                protected Class<?> findClass(String type) throws ClassNotFoundException {
                    if (!type.equals(name)) {
                        throw new ClassNotFoundException(type);
                    }
                    return defineClass(type, made, 0, made.length);
                }

                @Override
                public InputStream getResourceAsStream(String file) { // where TornadoVM reads the bytecode
                    return file.equals(name + ".class") ? new ByteArrayInputStream(made) : super.getResourceAsStream(file);
                }
            }.loadClass(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
