package dev.paraquiz.domain.view;

import java.util.List;

/** What the host sees after a round (FR-12): the key and how many players picked each choice. */
public record RevealInfo(int correctIndex, List<Integer> counts) {

    public RevealInfo {
        counts = List.copyOf(counts);
    }
}
