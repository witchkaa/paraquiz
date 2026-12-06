package dev.paraquiz.adapter.in.ws;

/**
 * Command payloads as records. Mapped only AFTER the JSON has passed {@code commands/<type>.payload.json}, so the
 * records need no validation of their own (ADR-0014).
 */
final class Payloads {

    private Payloads() {}

    record HostCreate(String quizId) {}

    record HostAuth(String pin, String hostToken) {}

    record HostKick(String pin, String hostToken, String playerId) {}

    record PlayerJoin(String pin, String nickname) {}

    record PlayerRejoin(String pin, String sessionToken) {}

    record PlayerAnswer(String pin, int questionIndex, int choiceIndex) {}
}
