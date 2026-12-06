package dev.paraquiz.domain.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** NFR-10, ADR-0012. */
class LatencyCompensationTest {

    private static Duration ms(long millis) {
        return Duration.ofMillis(millis);
    }

    @Test
    void exposesTheLimits() {
        assertThat(LatencyCompensation.MAX).isEqualTo(ms(500));
        assertThat(LatencyCompensation.LATE_GRACE).isEqualTo(ms(250));
    }

    @Nested
    class Sum {

        @Test
        void isFanoutDelayPlusMinRtt() {
            assertThat(LatencyCompensation.compensation(ms(30), ms(80))).isEqualTo(ms(110));
        }

        @Test
        void isZeroWithNoDelayAndNoRtt() {
            assertThat(LatencyCompensation.compensation(Duration.ZERO, Duration.ZERO)).isEqualTo(Duration.ZERO);
        }

        @Test
        void usesEitherPartAlone() {
            assertThat(LatencyCompensation.compensation(ms(40), Duration.ZERO)).isEqualTo(ms(40));
            assertThat(LatencyCompensation.compensation(Duration.ZERO, ms(60))).isEqualTo(ms(60));
        }
    }

    @Nested
    class Cap {

        @Test
        void isCappedAtMax() {
            assertThat(LatencyCompensation.compensation(ms(300), ms(300))).isEqualTo(LatencyCompensation.MAX);
        }

        @Test
        void exactlyMaxIsNotReduced() {
            assertThat(LatencyCompensation.compensation(ms(200), ms(300))).isEqualTo(ms(500));
        }

        @Test
        void oneMillisecondBelowMaxIsKept() {
            assertThat(LatencyCompensation.compensation(ms(200), ms(299))).isEqualTo(ms(499));
        }

        @Test
        void inflatedRttGivesNoAdvantageBeyondMax() {
            Duration atMax = LatencyCompensation.compensation(Duration.ZERO, ms(500));
            for (long rtt : new long[] {501, 1_000, 5_000, 60_000, 3_600_000}) {
                assertThat(LatencyCompensation.compensation(Duration.ZERO, ms(rtt)))
                        .as("rtt %d ms", rtt)
                        .isEqualTo(atMax)
                        .isEqualTo(LatencyCompensation.MAX);
            }
        }

        @Test
        void inflatedFanoutDelayGivesNoAdvantageBeyondMax() {
            assertThat(LatencyCompensation.compensation(Duration.ofHours(1), Duration.ZERO))
                    .isEqualTo(LatencyCompensation.MAX);
        }

        @Test
        void inflatedBothPartsStillCapAtMax() {
            assertThat(LatencyCompensation.compensation(Duration.ofDays(1), Duration.ofDays(1)))
                    .isEqualTo(LatencyCompensation.MAX);
        }

        @Test
        void neverExceedsMaxForAnyCombination() {
            for (long fanout = 0; fanout <= 1_000; fanout += 125) {
                for (long rtt = 0; rtt <= 1_000; rtt += 125) {
                    assertThat(LatencyCompensation.compensation(ms(fanout), ms(rtt)))
                            .isLessThanOrEqualTo(LatencyCompensation.MAX);
                }
            }
        }
    }

    @Nested
    class NegativeInputs {

        @Test
        void negativeRttIsTreatedAsZero() {
            assertThat(LatencyCompensation.compensation(ms(40), ms(-100))).isEqualTo(ms(40));
        }

        @Test
        void negativeFanoutDelayIsTreatedAsZero() {
            assertThat(LatencyCompensation.compensation(ms(-100), ms(60))).isEqualTo(ms(60));
        }

        @Test
        void negativePartsCannotCancelAPositiveOne() {
            // naive sum would be 100 + (-100) = 0; clamping each part first gives 100
            assertThat(LatencyCompensation.compensation(ms(-100), ms(100))).isEqualTo(ms(100));
        }

        @Test
        void bothNegativeGivesZeroNeverNegative() {
            assertThat(LatencyCompensation.compensation(ms(-5), ms(-7))).isEqualTo(Duration.ZERO);
            assertThat(LatencyCompensation.compensation(Duration.ofDays(-1), Duration.ofDays(-1)))
                    .isEqualTo(Duration.ZERO);
        }
    }
}
