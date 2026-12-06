/**
 * The pure game model (ADR-0015): no Spring, no I/O, no wall clock. Time comes from an injected
 * {@link java.time.InstantSource} (ADR-0005) so every rule is testable in milliseconds.
 */
package dev.paraquiz.domain;
