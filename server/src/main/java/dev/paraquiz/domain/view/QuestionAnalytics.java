package dev.paraquiz.domain.view;

import java.util.List;

/**
 * Item statistics for one question (ADR-0013). Statistics that are undefined for the sample (too few participants,
 * zero variance) are {@code null} rather than {@code NaN}, because JSON has no {@code NaN}.
 */
public record QuestionAnalytics(
        int questionIndex,
        String text,
        List<String> choices,
        int correctIndex,
        int responses,
        Double difficulty,
        Double discrimination,
        Double pointBiserial,
        List<Integer> choiceCounts,
        List<Integer> upperChoiceCounts,
        List<Integer> lowerChoiceCounts,
        Integer groupSize,
        Double meanCorrectTimeMs,
        List<QuestionFlag> flags) {

    public QuestionAnalytics {
        choices = List.copyOf(choices);
        choiceCounts = List.copyOf(choiceCounts);
        upperChoiceCounts = List.copyOf(upperChoiceCounts);
        lowerChoiceCounts = List.copyOf(lowerChoiceCounts);
        flags = List.copyOf(flags);
    }
}
