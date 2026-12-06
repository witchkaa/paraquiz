package dev.paraquiz.adapter.in.ws.json;

import static org.assertj.core.api.Assertions.assertThat;

import dev.paraquiz.domain.ErrorCode;
import dev.paraquiz.domain.Phase;
import dev.paraquiz.domain.view.PlayerView;
import dev.paraquiz.domain.view.QuestionFlag;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class WireJsonTest {

    private final JsonMapper mapper = WireJson.mapper();

    @Test
    void phaseIsWrittenInLowerCase() {
        assertThat(mapper.writeValueAsString(Phase.LEADERBOARD)).isEqualTo("\"leaderboard\"");
    }

    @Test
    void nullableComponentsArePresentAsNull() {
        PlayerView view = new PlayerView(
                PlayerView.ROLE, "123456", Phase.LOBBY, "Quiz", 1L, "p1", "Ann", 0, null, 1, -1, 3, null, null, null);
        JsonNode json = mapper.readTree(mapper.writeValueAsString(view));
        assertThat(json.has("rank")).isTrue();
        assertThat(json.get("rank").isNull()).isTrue();
        assertThat(json.get("question").isNull()).isTrue();
        assertThat(json.get("lastResult").isNull()).isTrue();
        assertThat(json.get("phase").stringValue()).isEqualTo("lobby");
        assertThat(json.has("ROLE")).isFalse();
    }

    @Test
    void enumsOfTheContractAreWrittenByName() {
        String json = mapper.writeValueAsString(Map.of("e", ErrorCode.TOO_LATE, "f", List.of(QuestionFlag.TOO_EASY)));
        assertThat(json).contains("\"TOO_LATE\"").contains("\"TOO_EASY\"");
    }
}
