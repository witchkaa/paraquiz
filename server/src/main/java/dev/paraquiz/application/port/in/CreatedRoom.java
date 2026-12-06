package dev.paraquiz.application.port.in;

/** A new room: its PIN and the secret that authorizes the host. */
public record CreatedRoom(String pin, String hostToken) {}
