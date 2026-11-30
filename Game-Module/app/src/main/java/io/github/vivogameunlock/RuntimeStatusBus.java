package io.github.vivogameunlock;

import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.CopyOnWriteArraySet;

/** In-process reactive wakeup from ConfigRequestReceiver to Compose UI without waiting for polling. */
public final class RuntimeStatusBus {
    private static final CopyOnWriteArraySet<Runnable> LISTENERS = new CopyOnWriteArraySet<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private RuntimeStatusBus() { }

    public static void addListener(Runnable listener) {
        if (listener != null) LISTENERS.add(listener);
    }

    public static void removeListener(Runnable listener) {
        if (listener != null) LISTENERS.remove(listener);
    }

    public static void notifyUpdated() {
        if (LISTENERS.isEmpty()) return;
        Runnable dispatch = () -> {
            for (Runnable r : LISTENERS) {
                try { r.run(); } catch (Throwable ignored) { }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) dispatch.run();
        else MAIN.post(dispatch);
    }
}
