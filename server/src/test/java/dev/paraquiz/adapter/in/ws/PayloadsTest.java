package dev.paraquiz.adapter.in.ws;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.adapter.in.ws.json.WireJson;
import dev.paraquiz.domain.Phase;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Review R12: a payload that does not map to its record is a client error (INVALID_PAYLOAD), never an exception. */
class PayloadsTest {

    private static final JsonMapper JSON = WireJson.mapper();

    @Test
    void anIndexBeyondIntIsUnreadableInsteadOfThrowing() {
        var payload = JSON.readTree("{\"pin\":\"123456\",\"questionIndex\":1099511627776,\"choiceIndex\":0}");
        assertThat(Payloads.read(JSON, payload, Payloads.PlayerAnswer.class)).isEmpty();
    }

    @Test
    void aWellFormedPayloadMaps() {
        var payload = JSON.readTree("{\"pin\":\"123456\",\"questionIndex\":3,\"choiceIndex\":1,\"extra\":true}");
        assertThat(Payloads.read(JSON, payload, Payloads.PlayerAnswer.class))
                .contains(new Payloads.PlayerAnswer("123456", 3, 1));
    }

    @Test
    void phasesMapFromTheWireNames() {
        assertThat(Payloads.phase("reveal")).contains(Phase.REVEAL);
        assertThat(Payloads.phase("lobby?")).isEmpty();
    }
}
