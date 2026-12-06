/**
 * Driving ports: the use cases the inbound adapters (WebSocket, REST) may call. Every method returns a
 * {@link dev.paraquiz.domain.Result} so the adapter can answer with an {@code ack} instead of an exception.
 */
package dev.paraquiz.application.port.in;
