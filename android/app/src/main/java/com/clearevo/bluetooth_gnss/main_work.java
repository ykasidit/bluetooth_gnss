package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.Log;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Slow answers of the method channel, off the main thread (R20-C1): listing apps with their
 * labels, opening a file another app provides. Each job runs on its own thread, so one that
 * hangs (a provider that never answers) holds nothing else; at most LIVE_MAX run at a time,
 * and one more is answered at once with its fallback, so the caller never waits for good.
 * The answer is given on the worker thread: the caller posts it to the main thread.
 */
final class main_work {
    static final String TAG = "btgnss_work";
    static final int LIVE_MAX = 4;
    static final AtomicInteger live = new AtomicInteger(0);

    private main_work() {
    }

    /** True when the job was started; false when it was answered with `fallback` at once. */
    static <T> boolean run(AtomicInteger live, String name, Callable<T> job, T fallback, Consumer<T> answer) {
        if (live.incrementAndGet() > LIVE_MAX) {
            live.decrementAndGet();
            Log.repeat(TAG, "busy " + name, "work: " + name + " not started, " + LIVE_MAX + " earlier jobs still run");
            answer.accept(fallback);
            return false;
        }
        final Thread t = new Thread(() -> {
            T v = fallback;
            try {
                v = job.call();
            } catch (Throwable tr) {
                // class only: the message can carry a file's address
                Log.repeat(TAG, "failed " + name + " " + tr.getClass().getSimpleName(),
                        "work: " + name + " failed (" + tr.getClass().getSimpleName() + ")");
            } finally {
                live.decrementAndGet();
            }
            answer.accept(v);
        }, "main_work_" + name);
        try {
            t.start();
        } catch (Throwable tr) {
            // no thread to be had
            live.decrementAndGet();
            answer.accept(fallback);
            return false;
        }
        return true;
    }
}
