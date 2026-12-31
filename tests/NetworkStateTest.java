package io.github.burimbasic.roadsigns;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class NetworkStateTest {
    private static void expect(boolean good, String reason) {
        if (!good) throw new AssertionError(reason);
    }

    public static void main(String[] args) {
        AtomicLong time = new AtomicLong();
        AtomicBoolean connected = new AtomicBoolean(true);
        AtomicInteger calls = new AtomicInteger();
        Queue<Runnable> worker = new ArrayDeque<>();
        NetworkState<Boolean> status = new NetworkState<>(worker::add, time::get, false, () -> {
            calls.incrementAndGet();
            return connected.get();
        });
        status.poll();
        expect(calls.get() == 0 && !status.current(), "Startup must never wait for the probe");
        worker.remove().run();
        expect(status.current(), "A recent connection can be used");
        time.set(2_000);
        status.poll(); // Intentionally leave the network worker blocked for the rest of the drive.
        RoadRules signs = new RoadRules(60, true, 0);
        RoadMatcher.Segment cached = new RoadMatcher.Segment(-.001, 0, .00015, 0, signs, RoadRules.NONE,
                Collections.singletonList("RU:5.19.1"), Collections.emptyList(), new CameraApproach(12, 100), null);
        for (long now = 3_000; now <= 20_000; now += 1_000) {
            time.set(now);
            status.poll();
            expect(worker.size() == 1, "Do not queue probes behind a blocked network service");
            SignMatcher.Fix fix = new SignMatcher.Fix(0, 0, 0, 10, 5, 0);
            RoadMatcher.Match result = RoadMatcher.match(fix, Collections.singletonList(cached));
            expect(result.limit == 60 && result.rules.noOvertaking,
                    "Read cached restrictions during the network stall");
            expect(result.rules.mapped.contains("RU:5.19.1"), "Show a cached crossing during the stall");
            expect(result.camera != null && result.camera.id == 12, "Match a cached camera during the stall");
        }
        expect(!status.current(), "Expire the previous online state during a stall");
        worker.remove().run();
        expect(!status.current(), "Do not reuse a delayed result as a fresh network check");
        status.poll();
        worker.remove().run();
        expect(status.current(), "A fresh check restores networking");
        connected.set(false);
        time.addAndGet(2_000);
        status.poll();
        worker.remove().run();
        expect(!status.current(), "Disconnection clears weather and traffic eligibility");
        Queue<Runnable> wifiWorker = new ArrayDeque<>();
        NetworkState<Integer> wifi = new NetworkState<>(wifiWorker::add, time::get, 0,
                () -> LiveBadge.wifiLevel(true, -65));
        wifi.poll();
        expect(wifi.current() == 0, "A Wi-Fi probe cannot hold up rendering");
        wifiWorker.remove().run();
        expect(wifi.current() == 2 && !status.current(), "Wi-Fi link does not require Internet access");
        time.addAndGet(8_001);
        expect(wifi.current() == 0, "A stale Wi-Fi signal is shown as disconnected");
        System.out.println("Cached road lookup during a stuck connectivity probe and reconnect passed");
    }
}
