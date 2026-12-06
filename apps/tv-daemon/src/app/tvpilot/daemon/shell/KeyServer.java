package app.tvpilot.daemon.shell;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;

/**
 * A long-lived key injector that the daemon starts in the shell user's context over its local ADB link
 * ({@code CLASSPATH=<apk> app_process / app.tvpilot.daemon.shell.KeyServer}), like {@code input keyevent} does
 * internally, but started once: each key then costs milliseconds instead of a ~0.7 s app_process start.
 *
 * <p>Protocol on stdin/stdout, one line each: {@code key <keycode> <times> <long 0|1>} answers {@code ok} or
 * {@code error <reason>}; it prints {@code ready} at start. It exits at end of input (the stream closes when
 * the daemon or the connection goes away). Never logs anything else.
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
            if (p.length != 4 || !"key".equals(p[0])) {
                out.println("error bad-command");
                continue;
            }
            try {
                int code = Integer.parseInt(p[1]);
                int times = Integer.parseInt(p[2]);
                boolean longPress = "1".equals(p[3]);
                for (int i = 0; i < times; i++) press(im, inject, code, longPress);
                out.println("ok");
            } catch (Throwable t) {
                out.println("error " + t.getClass().getSimpleName());
            }
        }
    }

    /** Same events as {@code input keyevent [--longpress]}. */
    private static void press(Object im, Method inject, int code, boolean longPress) throws Exception {
        long now = SystemClock.uptimeMillis();
        send(im, inject, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                InputDevice.SOURCE_KEYBOARD));
        if (longPress) {
            Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout());
            send(im, inject, new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS, InputDevice.SOURCE_KEYBOARD));
        }
        // Like input keyevent, a short press's UP carries the DOWN's time (injecting the DOWN waits until the app
        // has handled it, so a later timestamp could make an app that times presses see a long press).
        send(im, inject, new KeyEvent(now, longPress ? SystemClock.uptimeMillis() : now, KeyEvent.ACTION_UP, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private static void send(Object im, Method inject, KeyEvent e) throws Exception {
        if (!(Boolean) inject.invoke(im, e, INJECT_WAIT_FOR_FINISH)) throw new IllegalStateException("rejected");
    }
}
