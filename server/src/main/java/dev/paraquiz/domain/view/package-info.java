/**
 * Read models sent to clients: {@code HostView}, {@code PlayerView} and their parts (ADR-0004).
 *
 * <p>These records mirror {@code contract/schemas/views/*.json} field for field (same names, same nullability) so the
 * JSON mapping in the adapter is trivial and the contract tests can compare them directly. Phase is the domain enum;
 * lower-casing it for the wire is the adapter's job.
 *
 * <p><b>Nulls:</b> this is the ONLY package of the domain where {@code null} is allowed. A component that the contract
 * declares as {@code X | null} is a plain nullable record component here (boxed for numbers). Everywhere else the
 * domain uses {@link java.util.Optional} or {@link dev.paraquiz.domain.Result}.
 *
 * <p><b>NFR-1:</b> the projections are built field by field in {@code GameRoom}. No player-facing type carries the
 * correct answer except {@link dev.paraquiz.domain.view.AnswerResult}, which is only present after the round ended.
 */
package dev.paraquiz.domain.view;
