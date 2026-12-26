package demo.universe;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.beehive.jitllm.api.CancellationToken;
import org.beehive.jitllm.api.GenerationRequest;
import org.beehive.jitllm.api.GenerationSession;
import org.beehive.jitllm.api.LocalModel;
import org.beehive.jitllm.api.LocalModels;
import org.beehive.jitllm.api.ModelOptions;
import org.beehive.jitllm.api.TextGenerationModel;
import org.beehive.jitllm.api.ThinkingMode;
import org.beehive.jitllm.runtime.backend.BackendId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/** A language model that writes the law which somebody wishes for. It sits in this process, and shares the GPU with the stars. */
@ApplicationScoped
public class Wisher {

    /** NONE: nobody has pointed to a model yet. */
    enum State {
        NONE, LOADING, READY, FAILED
    }

    /** Somebody pressed Stop. */
    static final class Stopped extends Exception {
    }

    static final String RULES = """
            You write the laws of physics for a galaxy simulation, in Java. A person makes a wish; you answer with exactly two Java methods and nothing else.

            float gravity(float mass, float r, float time)
              The pull of a body on a star. Positive pulls together, negative pushes apart, 0 is no force.
              mass is the mass of the body, r the distance (0.4 to 30, most stars are at 2 to 10), time the seconds since this law began (starts at 0).
              Newton's law is mass / (r * r). Always multiply by mass. Under Newton the galaxy is stable.
              People watch for about ten seconds, so the effect has to be plain to see within five. A factor of 1.2 is invisible; 3 is clear; 10 is violent.
              Shrinking needs a stronger pull (3 or more times Newton), growing a push (negative). A weaker pull only lets stars drift away.
              Anything that beats, swings or repeats needs time inside sin, with a period of 1 to 4 seconds: sin(3.0 * time) takes 2 seconds. Let it swing widely, also below zero if it should be wild.
              First one thing and then another: use time, for example time < 3.0 ? a : b.
              To gather stars at a distance d: pull where r > d and push where r < d.
            float blackHole()
              The size of the black hole in the middle: 0 for none, 0.2 is small, 0.5 is large, 2 is the most. Return 0 unless the wish names a black hole.

            Only arithmetic, if, the ?: operator, float variables, and sqrt sin cos exp abs pow min max are available. No loops, no Math., no other methods, no imports.
            Write one short comment above gravity that says what the law does. No markdown, no explanation.

            Example. Wish: Newton, but a little weaker far away
            /** Like Newton, but weaker beyond distance 6. */
            float gravity(float mass, float r, float time) {
                float far = r > 6.0 ? 0.7 : 1.0;
                return far * mass / (r * r);
            }

            float blackHole() {
                return 0;
            }""";

    private static final int CONTEXT = 8192;
    private static final int FULL = 7000; // then the conversation begins again, in a pause
    private static final int TRIES = 3;
    private static final Logger LOG = Logger.getLogger("Universe");

    @ConfigProperty(name = "universe.model")
    Optional<String> file;
    @Inject
    Universe universe;

    private final ExecutorService thread = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("wisher").daemon().factory());
    private LocalModel model;
    private GenerationSession talk; // one long conversation, so the model never reads its instructions twice, and knows what "the same, but" means
    private String mine = ""; // the last law that the model knows about
    private volatile CancellationToken stop = new CancellationToken();
    private volatile State state = State.NONE;
    private volatile String problem;
    private volatile Runnable listener = () -> { };

    void start(@Observes StartupEvent event) {
        if (file.isPresent() && !file.get().isBlank()) {
            use(file.get());
        }
    }

    /** Loads a model, unless there is one already. {@link #listen} tells how it went. @param file a GGUF file on this computer */
    synchronized void use(String file) {
        if (state == State.LOADING || state == State.READY) {
            return;
        }
        problem = null;
        become(State.LOADING);
        thread.submit(() -> {
            try {
                while (!universe.ready()) { // one after the other: the stars are what people came for
                    if (!universe.problem().isEmpty()) {
                        throw new IllegalStateException("there is no universe");
                    }
                    Thread.sleep(50);
                }
                long begin = System.nanoTime();
                Path path = path(file);
                if (Files.isDirectory(path)) {
                    throw new IllegalArgumentException(path + " is a folder. Take the .gguf file in it");
                }
                if (!Files.isRegularFile(path)) {
                    throw new IllegalArgumentException("there is no file " + path);
                }
                open(path);
                warm();
                LOG.infof("Ready for wishes after %.0f s: %s", (System.nanoTime() - begin) / 1e9, path.getFileName());
            } catch (Throwable t) {
                LOG.errorf("No wishes: %s", t.getMessage());
                LOG.debug("The model did not start", t);
                shut();
                problem = t.getMessage() == null ? t.toString() : t.getMessage();
                become(State.FAILED);
            }
        });
    }

    /** People paste paths with quotes around them, or the way a terminal writes them. */
    static Path path(String text) {
        return Path.of(text.strip().replaceAll("^(['\"])(.*)\\1$", "$2").replace("\\ ", " ").replaceFirst("^~(?=/)", System.getProperty("user.home")));
    }

    private void open(Path path) throws Exception {
        var gpu = BackendId.of(System.getProperty("os.name").startsWith("Mac") ? "metal" : "cuda");
        for (var thinking : new ThinkingMode[] {ThinkingMode.DISABLED, ThinkingMode.DEFAULT}) {
            var options = ModelOptions.builder().contextLength(CONTEXT).backend(gpu).thinkingMode(thinking).build();
            try {
                model = LocalModels.load(path, options);
                talk = ((TextGenerationModel) model).newSession();
                return;
            } catch (IllegalArgumentException e) { // some models cannot think, and do not like to be told not to
                if (model != null) {
                    model.close();
                    model = null;
                }
                if (thinking == ThinkingMode.DEFAULT) {
                    throw e;
                }
            }
        }
    }

    /** Lets the model read its instructions, which takes the longest, and write one law that nobody sees. */
    private void warm() {
        become(State.LOADING);
        talk.reset();
        write("Wish: Newton's law, as it is", piece -> { }, new CancellationToken());
        mine = Law.FIRST;
        become(State.READY);
    }

    State state() {
        return state;
    }

    /** Why the last model did not start, or null. */
    String problem() {
        return problem;
    }

    /** @param listener is told when {@link #state()} is another one */
    void listen(Runnable listener) {
        this.listener = listener;
    }

    private void become(State next) {
        state = next;
        listener.run();
    }

    /** Ends the wish that is being written, if there is one. */
    void stop() {
        stop.cancel();
    }

    /** A law that is in force now. @param millis from its text to the first picture under it */
    record Granted(String law, double millis) {
    }

    /**
     * Writes a law and puts it into force. If it does not compile, the model hears why, and tries again.
     *
     * @param piece gets the law while it is written @param again is told what was wrong, before the next try
     */
    Granted grant(String wish, Consumer<String> piece, Consumer<String> again) throws Exception {
        if (state != State.READY) {
            throw new Law.Broken("The language model is not ready yet");
        }
        String asked = wish.strip().replaceAll("\\s+", " ");
        if (asked.isEmpty() || asked.length() > 200) {
            throw new Law.Broken(asked.isEmpty() ? "Wish for something" : "That wish is too long");
        }
        var token = new CancellationToken();
        stop = token;
        try {
            return thread.submit(() -> {
                universe.share(true);
                try {
                    return grant(asked, piece, again, token);
                } finally {
                    universe.share(false);
                    if (talk.position() > FULL) {
                        become(State.LOADING);
                        thread.submit(this::warm);
                    }
                }
            }).get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    private Granted grant(String wish, Consumer<String> piece, Consumer<String> again, CancellationToken token) throws Exception {
        String now = universe.law();
        String say = (now.equals(mine) ? "" : now.equals(Law.FIRST) ? "Newton's law is in force again, as at the beginning.\n" : "The law in force now is:\n" + withTime(now) + "\n") + "Wish: " + wish;
        mine = now;
        for (int i = 1;; i++) {
            String law = clean(write(say, piece, token));
            if (token.isCancelled()) {
                throw new Stopped();
            }
            try {
                double millis = universe.change(law);
                mine = law;
                return new Granted(law, millis);
            } catch (Law.Broken e) {
                LOG.infof("The model wrote a law that does not work. %s", e.getMessage());
                if (i == TRIES) {
                    throw new Law.Broken("The language model found no law for this. " + e.getMessage());
                }
                again.accept(e.getMessage());
                say = "That does not compile. " + e.getMessage() + ". Answer with both corrected methods only.";
            }
        }
    }

    /** The model copies what it sees, and would miss the time later. */
    static String withTime(String law) {
        return law.replaceFirst("(\\bgravity\\s*\\(\\s*float\\s+\\w+\\s*,\\s*float\\s+\\w+)\\s*\\)", "$1, float time)");
    }

    private String write(String say, Consumer<String> piece, CancellationToken token) {
        return talk.generate(GenerationRequest.builder().systemPrompt(RULES).prompt(say).maxNewTokens(400).temperature(0f).cancellation(token)
                .onEvent(e -> piece.accept(e.text())).build()).text();
    }

    /** Models like to wrap code, and to write more Java than is needed here. */
    static String clean(String text) {
        return text.replaceAll("(?s)<think>.*?</think>", "").replaceAll("```(java)?", "").replaceAll("\\b(?:(?:public|private|static|final) +)+(?=float\\b)", "")
                .replaceAll("\\bMath\\.", "").replaceAll("\\(float\\) *", "").strip() + "\n";
    }

    void close(@Observes ShutdownEvent event) throws Exception {
        stop.cancel();
        thread.submit(this::shut);
        thread.shutdown();
        thread.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS);
    }

    private void shut() {
        if (talk != null) {
            talk.close();
            talk = null;
        }
        if (model != null) {
            model.close();
            model = null;
        }
    }
}
