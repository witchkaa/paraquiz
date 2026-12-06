package dev.paraquiz.adapter.out.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class InMemoryDeadlineSchedulerTest {

    private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");

    private final InMemoryDeadlineScheduler scheduler = new InMemoryDeadlineScheduler();

    @Test
    void returnsOnlyDeadlinesThatHavePassedOldestFirst() {
        scheduler.schedule("b", T0.plusSeconds(2));
        scheduler.schedule("a", T0.plusSeconds(1));
        scheduler.schedule("c", T0.plusSeconds(10));
        assertThat(scheduler.due(T0)).isEmpty();
        assertThat(scheduler.due(T0.plusSeconds(2))).containsExactly("a", "b");
    }

    @Test
    void aClaimedPinIsNotReturnedTwice() {
        scheduler.schedule("a", T0);
        assertThat(scheduler.due(T0)).containsExactly("a");
        assertThat(scheduler.due(T0.plusSeconds(60))).isEmpty();
    }

    @Test
    void schedulingAgainReplacesTheDeadline() {
        scheduler.schedule("a", T0);
        scheduler.schedule("a", T0.plusSeconds(20));
        assertThat(scheduler.due(T0.plusSeconds(10))).isEmpty();
        assertThat(scheduler.due(T0.plusSeconds(20))).containsExactly("a");
    }

    @Test
    void cancelRemovesTheDeadline() {
        scheduler.schedule("a", T0);
        scheduler.cancel("a");
        scheduler.cancel("never-scheduled");
        assertThat(scheduler.due(T0.plusSeconds(60))).isEmpty();
    }
}
