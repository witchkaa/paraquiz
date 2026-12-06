/**
 * Spring wiring (ADR-0015). The only place besides the adapters that may use Spring: domain and application stay plain
 * Java and are assembled here. Profiles pick the adapter set: {@code memory} (default) or {@code redis} (ADR-0011).
 */
package dev.paraquiz.config;
