package io.github.burimbasic.roadsigns;

import java.util.concurrent.Executor;

/** Checks Android connectivity off the reader thread, with no wait for a stuck probe. */
final class NetworkState<T> {
    private static final long POLL_MS = 2_000;
    private static final long MAX_SAMPLE_AGE_MS = 8_000;
    interface Probe<T> { T read(); }
    interface Clock { long elapsed(); }

    private final Executor worker;
    private final Clock clock;
    private final T unavailable;
    private final Probe<T> probe;
    private long nextPoll;
    private volatile boolean checking;
    private volatile Sample<T> sample;

    NetworkState(Executor worker, Clock clock, T unavailable, Probe<T> probe) {
        this.worker = worker;
        this.clock = clock;
        this.unavailable = unavailable;
        this.probe = probe;
    }

    // The overlay calls poll from its main thread; only the worker can finish a probe.
    void poll() {
        long now = clock.elapsed();
        if (checking || now < nextPoll) return;
        nextPoll = now + POLL_MS;
        checking = true;
        try {
            worker.execute(() -> {
                try {
                    sample = new Sample<>(now, probe.read());
                } catch (RuntimeException ignored) {
                    sample = new Sample<>(now, unavailable);
                } finally {
                    checking = false;
                }
            });
        } catch (RuntimeException ignored) {
            checking = false;
        }
    }

    T current() {
        Sample<T> last = sample;
        if (last == null) return unavailable;
        long age = clock.elapsed() - last.startedAt;
        return age >= 0 && age <= MAX_SAMPLE_AGE_MS ? last.value : unavailable;
    }

    private static final class Sample<T> {
        final long startedAt;
        final T value;

        Sample(long startedAt, T value) {
            this.startedAt = startedAt;
            this.value = value;
        }
    }
}
