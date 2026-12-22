package app.androidtv.mcpserver.shell.legacy;

import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/**
 * A long-lived key injector that the server starts in the shell user's context over its local ADB link
 * ({@code CLASSPATH=<apk> app_process / app.androidtv.mcpserver.shell.legacy.KeyServer}), like {@code input keyevent} does
 * internally, but started once: each key then costs milliseconds instead of a ~0.7 s app_process start.
 *
 * <p>Protocol on stdin/stdout, one line each: {@code key <keycode> <times> <long 0|1> [<input source>]} (the
 * source defaults to the keyboard) answers {@code ok} or
 * {@code error <reason>}; {@code media <package> <cmd> <arg>} sends a transport control to that package's media
 * session (cmd play, pause, toggle, stop, next, previous, fast_forward, rewind, seek_to, seek_relative; arg in
 * ms) and answers {@code ok}, {@code error no-session} or {@code error no-seek}. It prints {@code ready} at start. It exits at end of input (the stream closes when
 * the server or the connection goes away). Never logs anything else.
 */
public final class KeyServer {
    private static final int INJECT_WAIT_FOR_FINISH = 2;

    private KeyServer() {}

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, true, "UTF-8");
        Object im;
        Method inject;
        try {
            Class<?> c = Class.forName("android.hardware.input.InputManager");
            im = c.getMethod("getInstance").invoke(null);
            inject = c.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (Throwable t) {
            out.println("error no-input-manager");
            return;
        }
        out.println("ready");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = in.readLine()) != null) {
            String[] p = line.trim().split(" ");
            if (p.length == 4 && "media".equals(p[0])) {
                try {
                    out.println(media(p[1], p[2], Long.parseLong(p[3])));
                } catch (Throwable t) {
                    out.println("error " + t.getClass().getSimpleName());
                }
                continue;
            }
            if ((p.length != 4 && p.length != 5) || !"key".equals(p[0])) {
                out.println("error bad-command");
                continue;
            }
            try {
                int code = Integer.parseInt(p[1]);
                int times = Integer.parseInt(p[2]);
                boolean longPress = "1".equals(p[3]);
                int source = p.length == 5 ? Integer.parseInt(p[4]) : InputDevice.SOURCE_KEYBOARD;
                for (int i = 0; i < times; i++) press(im, inject, code, longPress, source);
                out.println("ok");
            } catch (Throwable t) {
                out.println("error " + t.getClass().getSimpleName());
            }
        }
    }

    /** The shell's identity for MediaController calls (it holds MEDIA_CONTENT_CONTROL, like the media command). */
    private static final Context SHELL = new ContextWrapper(null) {
        @Override
        public String getPackageName() {
            return "com.android.shell";
        }

        @Override
        public String getOpPackageName() {
            return "com.android.shell";
        }
    };

    /** A transport control to pkg's media session, as the shell's media command reaches sessions. */
    static String media(String pkg, String cmd, long arg) throws Exception {
        MediaController c = controller(pkg);
        if (c == null) return "error no-session";
        MediaController.TransportControls t = c.getTransportControls();
        PlaybackState st = c.getPlaybackState();
        switch (cmd) {
            case "play": t.play(); break;
            case "pause": t.pause(); break;
            case "toggle":
                if (st != null && (st.getState() == PlaybackState.STATE_PLAYING
                        || st.getState() == PlaybackState.STATE_BUFFERING)) t.pause();
                else t.play();
                break;
            case "stop": t.stop(); break;
            case "next": t.skipToNext(); break;
            case "previous": t.skipToPrevious(); break;
            case "fast_forward": t.fastForward(); break;
            case "rewind": t.rewind(); break;
            case "seek_to":
            case "seek_relative": {
                if (st == null || (st.getActions() & PlaybackState.ACTION_SEEK_TO) == 0) return "error no-seek";
                long target = arg;
                if ("seek_relative".equals(cmd)) {
                    long pos = st.getPosition();
                    if (st.getState() == PlaybackState.STATE_PLAYING && st.getLastPositionUpdateTime() > 0) {
                        pos += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime())
                                * (double) st.getPlaybackSpeed());
                    }
                    target = pos + arg;
                }
                t.seekTo(Math.max(0, target));
                break;
            }
            default:
                return "error bad-command";
        }
        return "ok";
    }

    private static MediaController controller(String pkg) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, "media_session");
        Object sm = Class.forName("android.media.session.ISessionManager$Stub").getMethod("asInterface", IBinder.class)
                .invoke(null, b);
        Method getSessions = null;
        for (Method m : sm.getClass().getMethods()) {
            if (m.getName().equals("getSessions") && m.getParameterTypes().length == 2) getSessions = m;
        }
        if (getSessions == null) throw new IllegalStateException("no getSessions");
        Object res = getSessions.invoke(sm, (ComponentName) null, 0);
        if (!(res instanceof List)) res = res.getClass().getMethod("getList").invoke(res); // ParceledListSlice
        for (Object o : (List<?>) res) {
            MediaController c = new MediaController(SHELL, token(o));
            if (pkg.equals(c.getPackageName())) return c;
        }
        return null;
    }

    private static MediaSession.Token token(Object o) throws Exception {
        if (o instanceof MediaSession.Token) return (MediaSession.Token) o;
        // Older releases list ISessionController binders: wrap one in a Token.
        Object controller = Class.forName("android.media.session.ISessionController$Stub")
                .getMethod("asInterface", IBinder.class).invoke(null, (IBinder) o);
        for (Constructor<?> k : MediaSession.Token.class.getDeclaredConstructors()) {
            if (k.getParameterTypes().length == 1 && k.getParameterTypes()[0].isInstance(controller)) {
                k.setAccessible(true);
                return (MediaSession.Token) k.newInstance(controller);
            }
        }
        throw new IllegalStateException("no token");
    }

    /** Same events as {@code input keyevent [--longpress]}, from this input source. */
    private static void press(Object im, Method inject, int code, boolean longPress, int source) throws Exception {
        long now = SystemClock.uptimeMillis();
        send(im, inject, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                source));
        if (longPress) {
            Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout());
            send(im, inject, new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS, source));
        }
        // Like input keyevent, a short press's UP carries the DOWN's time (injecting the DOWN waits until the app
        // has handled it, so a later timestamp could make an app that times presses see a long press).
        send(im, inject, new KeyEvent(now, longPress ? SystemClock.uptimeMillis() : now, KeyEvent.ACTION_UP, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source));
    }

    private static void send(Object im, Method inject, KeyEvent e) throws Exception {
        if (!(Boolean) inject.invoke(im, e, INJECT_WAIT_FOR_FINISH)) throw new IllegalStateException("rejected");
    }
}
