package dev.paraquiz.domain.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** NFR-10: the minimum of the last N RTT samples is what the server trusts. */
class RttWindowTest {

    private static Duration ms(long millis) {
        return Duration.ofMillis(millis);
    }

    @Test
    void isZeroWhenEmpty() {
        assertThat(new RttWindow(5).min()).isEqualTo(Duration.ZERO);
    }

    @Test
    void minOfASingleSampleIsThatSample() {
        RttWindow window = new RttWindow(5);
        window.add(ms(80));
        assertThat(window.min()).isEqualTo(ms(80));
    }

    @Test
    void minIsTheSmallestSampleInTheWindow() {
        RttWindow window = new RttWindow(5);
        window.add(ms(120));
        window.add(ms(40));
        window.add(ms(90));
        assertThat(window.min()).isEqualTo(ms(40));
    }

    @Test
    void oldestSampleIsEvictedWhenTheWindowIsFull() {
        RttWindow window = new RttWindow(3);
        window.add(ms(10)); // will be evicted
        window.add(ms(50));
        window.add(ms(80));
        assertThat(window.min()).isEqualTo(ms(10));
        window.add(ms(120)); // window is now [50, 80, 120]
        assertThat(window.min()).isEqualTo(ms(50));
        window.add(ms(200)); // [80, 120, 200]
        assertThat(window.min()).isEqualTo(ms(80));
    }

    @Test
    void windowOfOneKeepsOnlyTheLatestSample() {
        RttWindow window = new RttWindow(1);
        window.add(ms(10));
        window.add(ms(300));
        assertThat(window.min()).isEqualTo(ms(300));
    }

    @Test
    void negativeSamplesAreIgnored() {
        RttWindow window = new RttWindow(3);
        window.add(ms(70));
        window.add(ms(-5));
        window.add(Duration.ofDays(-1));
        assertThat(window.min()).isEqualTo(ms(70));
    }

    @Test
    void negativeSamplesDoNotEvictValidOnes() {
        RttWindow window = new RttWindow(2);
        window.add(ms(10));
        window.add(ms(60));
        window.add(ms(-1));
        window.add(ms(-1));
        assertThat(window.min()).isEqualTo(ms(10));
    }

    @Test
    void onlyNegativeSamplesLeaveTheWindowEmpty() {
        RttWindow window = new RttWindow(3);
        window.add(ms(-20));
        assertThat(window.min()).isEqualTo(Duration.ZERO);
    }

    @Test
    void aZeroSampleIsValid() {
        RttWindow window = new RttWindow(3);
        window.add(ms(30));
        window.add(Duration.ZERO);
        assertThat(window.min()).isEqualTo(Duration.ZERO);
    }

    @Test
    void aSpoofedHugeSampleCannotRaiseTheMinimumAboveRealOnes() {
        RttWindow window = new RttWindow(5);
        window.add(ms(40));
        window.add(Duration.ofHours(1));
        assertThat(window.min()).isEqualTo(ms(40));
    }
}
