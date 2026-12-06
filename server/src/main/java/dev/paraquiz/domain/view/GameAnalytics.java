package dev.paraquiz.domain.view;

import java.util.List;

/**
 * Post-game item analysis for the host (FR-18, ADR-0013). {@code reliableSample} is false below 10 participants so the
 * UI can warn that the numbers are noisy.
 */
public record GameAnalytics(
        int participants, boolean reliableSample, Double meanCorrectRate, Double kr20, List<QuestionAnalytics> questions) {

    public GameAnalytics {
        questions = List.copyOf(questions);
    }
}
