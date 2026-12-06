/**
 * Use cases (ADR-0015). Depends only on the domain and the JDK: no Spring annotations, so the services are wired in
 * {@code config} and unit-tested with the in-memory adapters, without a Spring context.
 */
package dev.paraquiz.application;
