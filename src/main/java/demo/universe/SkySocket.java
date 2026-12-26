package demo.universe;

import io.quarkus.websockets.next.CloseReason;
import io.quarkus.websockets.next.OnBinaryMessage;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.vertx.core.buffer.Buffer;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import org.jboss.logging.Logger;
import tools.jackson.databind.ObjectMapper;

/** The page asks for one picture after the other, and sends laws. The newest page gets the universe. */
@Singleton
@WebSocket(path = "/sky")
public class SkySocket {

    private static final int MOVED = 4000; // tells the older page not to come back by itself
    private static final Logger LOG = Logger.getLogger("Universe");

    /** One of them: a look, which asks for a picture; a law; a wish for one; the wish to begin again; a second galaxy; to stop writing; or the file of a language model. */
    public record Wish(Universe.Look look, String law, String wish, Boolean again, Boolean collide, Boolean stop, String model) {
    }

    /**
     * @param ready false while the kernels are compiled @param law the text in force @param millis what a change took @param broken why there was none
     * @param coming the second galaxy is here @param piece the next letters of a law that is being written @param retry why the model has to write it again
     * @param wishes whether there is a language model @param trouble why the last one did not start
     */
    public record News(boolean ready, int stars, String problem, String law, Double millis, String broken, boolean coming, String piece, String retry, Wisher.State wishes, String trouble) {
    }

    @Inject
    Universe universe;
    @Inject
    Wisher wisher;
    @Inject
    ObjectMapper json;

    private volatile WebSocketConnection page;

    @PostConstruct
    void listen() {
        wisher.listen(() -> {
            var to = page;
            if (to != null) {
                send(to, news(null, null, null, false, null, null));
            }
        });
    }

    @OnOpen
    void open(WebSocketConnection next) {
        var before = page;
        page = next;
        if (before != null && before.isOpen()) {
            before.close(new CloseReason(MOVED, "moved")).subscribe().with(done -> { }, failed -> { });
        }
        send(next, news(universe.law(), null, null, universe.both(), null, null));
    }

    @OnClose
    void close(WebSocketConnection gone) {
        if (page == gone) {
            page = null;
        }
    }

    @OnBinaryMessage
    void camera(Buffer image) {
        universe.see(image.getBytes());
    }

    @OnTextMessage
    void wish(String text, WebSocketConnection from) throws Exception {
        var wish = json.readValue(text, Wish.class);
        if (!universe.ready()) {
            send(from, news(null, null, null, false, null, null));
        } else if (wish.stop != null) {
            wisher.stop();
        } else if (wish.model != null) {
            wisher.use(wish.model);
        } else if (wish.look != null) {
            show(from, Buffer.buffer(universe.frame(wish.look)));
        } else {
            Thread.ofVirtual().start(() -> change(wish, from)); // the pictures go on meanwhile
        }
    }

    private void change(Wish wish, WebSocketConnection from) {
        try {
            if (wish.again != null) {
                universe.again();
                send(from, news(Law.FIRST, null, null, false, null, null));
            } else if (wish.collide != null) {
                universe.collide();
                send(from, news(null, null, null, true, null, null));
            } else if (wish.wish != null) {
                var granted = wisher.grant(wish.wish, piece -> send(from, news(null, null, null, false, piece, null)), why -> send(from, news(null, null, null, false, null, why)));
                send(from, news(granted.law(), granted.millis(), null, false, null, null));
            } else {
                send(from, news(null, universe.change(wish.law), null, false, null, null));
            }
        } catch (Law.Broken e) {
            send(from, news(wish.wish == null ? null : universe.law(), null, e.getMessage(), false, null, null));
        } catch (Wisher.Stopped e) {
            send(from, news(universe.law(), null, "Stopped", false, null, null));
        } catch (Exception e) {
            LOG.error("The universe did not change", e);
            send(from, news(wish.wish == null ? null : universe.law(), null, "That did not work: " + e.getMessage(), false, null, null));
        }
    }

    private News news(String law, Double millis, String broken, boolean coming, String piece, String retry) {
        return new News(universe.ready(), universe.count(), universe.problem(), law, millis, broken, coming, piece, retry, wisher.state(), wisher.problem());
    }

    private void send(WebSocketConnection to, News news) {
        if (to.isOpen()) {
            try {
                to.sendTextAndAwait(json.writeValueAsString(news));
            } catch (RuntimeException e) { // the page left just now
                LOG.debug("Nobody is there", e);
            }
        }
    }

    private static void show(WebSocketConnection to, Buffer picture) {
        try {
            to.sendBinaryAndAwait(picture);
        } catch (RuntimeException e) { // the page left just now
            LOG.debug("Nobody is there", e);
        }
    }
}
