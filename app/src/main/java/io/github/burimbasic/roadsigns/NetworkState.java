package io.github.burimbasic.roadsigns;

import java.util.concurrent.Executor;

/** Checks Android connectivity off the reader thread, with no wait for a stuck probe. */
final class NetworkState {
    private static final long POLL_MS = 2_000;
    private static final long MAX_SAMPLE_AGE_MS = 8_000;
    interface Probe { boolean isConnected(); }
    interface Clock { long elapsed(); }

    private final Executor worker;
    private final Clock clock;
    private final Probe probe;
    private long nextPoll;
    private volatile boolean checking;
    private volatile Sample sample;

    NetworkState(Executor worker, Clock clock, Probe probe) {
        this.worker = worker;
        this.clock = clock;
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
                    sample = new Sample(now, probe.isConnected());
                } catch (RuntimeException ignored) {
                    sample = new Sample(now, false);
                } finally {
                    checking = false;
                }
            });
        } catch (RuntimeException ignored) {
            checking = false;
        }
    }

    boolean available() {
        Sample last = sample;
        if (last == null || !last.connected) return false;
        long age = clock.elapsed() - last.startedAt;
        return age >= 0 && age <= MAX_SAMPLE_AGE_MS;
    }

    private static final class Sample {
        final long startedAt;
        final boolean connected;

        Sample(long startedAt, boolean connected) {
            this.startedAt = startedAt;
            this.connected = connected;
        }
    }
}
