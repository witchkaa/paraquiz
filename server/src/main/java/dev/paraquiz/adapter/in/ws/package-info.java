/**
 * Driving adapter for the game protocol: one plain WebSocket per tab at {@code /ws} (ADR-0010), contract-validated
 * frames (ADR-0014), rate limiting and latency measurement (ADR-0012), and the fan-out of room events to the local
 * sockets of each room (ADR-0011).
 */
package dev.paraquiz.adapter.in.ws;
