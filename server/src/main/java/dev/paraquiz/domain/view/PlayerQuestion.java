package dev.paraquiz.domain.view;

/**
 * The running question as a phone shows it (FR-9): only the number of coloured buttons, no choice texts and no key
 * (NFR-1). Times are epoch milliseconds.
 */
public record PlayerQuestion(String text, int choicesCount, int timeLimitSec, long startedAt, long endsAt) {}
