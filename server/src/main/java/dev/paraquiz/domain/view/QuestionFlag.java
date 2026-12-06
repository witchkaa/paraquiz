package dev.paraquiz.domain.view;

/** Problems item analysis can detect in a question (ADR-0013); declared in the order they are reported. */
public enum QuestionFlag {
    /** difficulty above 0.9. */
    TOO_EASY,
    /** difficulty below 0.2. */
    TOO_HARD,
    /** discrimination in [0, 0.2). */
    LOW_DISCRIMINATION,
    /** discrimination below 0: the strong students got it wrong more often; check the key. */
    NEGATIVE_DISCRIMINATION,
    /** a wrong choice attracts the upper group more than the lower group. */
    STRONG_DISTRACTOR
}
