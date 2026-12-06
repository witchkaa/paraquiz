package dev.paraquiz.domain.view;

import java.util.List;

/**
 * The running question as the projector shows it: text and choice texts, never the key (the projector is visible to
 * the players). Times are epoch milliseconds.
 */
public record HostQuestion(String text, List<String> choices, int timeLimitSec, long startedAt, long endsAt) {

    public HostQuestion {
        choices = List.copyOf(choices);
    }
}
