/**
 * Driven ports: what the use cases need from the outside world (storage, locking, events, timers, secrets). Each has an
 * in-memory implementation (profile {@code memory}) and a Redis one (profile {@code redis}, ADR-0011).
 */
package dev.paraquiz.application.port.out;
