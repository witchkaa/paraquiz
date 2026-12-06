/**
 * In-memory implementations of the driven ports for the {@code memory} profile (single instance, no Redis) and for fast
 * unit tests of the use cases. Same contracts as the Redis adapters (ADR-0011), minus durability.
 */
package dev.paraquiz.adapter.out.memory;
