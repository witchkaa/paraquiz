package dev.paraquiz.adapter.out.memory;

import dev.paraquiz.application.port.out.DeadlineScheduler;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deadlines in a map. {@link #due(Instant)} claims an entry with {@code remove(pin, deadline)}, which only succeeds if
 * nobody rescheduled the PIN in between, so a fresh deadline is never swallowed by an old claim.
 */
public final class InMemoryDeadlineScheduler implements DeadlineScheduler {

    private final Map<String, Instant> deadlines = new ConcurrentHashMap<>();

    @Override
    public void schedule(String pin, Instant deadline) {
        deadlines.put(pin, deadline);
    }

    @Override
    public void cancel(String pin) {
        deadlines.remove(pin);
    }

    @Override
    public List<String> due(Instant now) {
        List<Map.Entry<String, Instant>> expired = deadlines.entrySet().stream()
                .filter(entry -> !entry.getValue().isAfter(now))
                .map(entry -> Map.entry(entry.getKey(), entry.getValue())) // detach from the live map
                .sorted(Map.Entry.comparingByValue())
                .toList();
        List<String> claimed = new ArrayList<>(expired.size());
        for (Map.Entry<String, Instant> entry : expired) {
            if (deadlines.remove(entry.getKey(), entry.getValue())) {
                claimed.add(entry.getKey());
            }
        }
        return claimed;
    }
}
