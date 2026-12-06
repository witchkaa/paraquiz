/**
 * Redis implementations of the driven ports for the {@code redis} profile (ADR-0011): rooms, locks, round deadlines,
 * tokens and the join limit live in Redis so that any instance can serve any command and an instance can die without
 * losing a game (NFR-9). Everything Redis-specific (keys, Lua scripts, JSON layout) stays inside this package; the
 * application layer only sees the ports.
 */
package dev.paraquiz.adapter.out.redis;
