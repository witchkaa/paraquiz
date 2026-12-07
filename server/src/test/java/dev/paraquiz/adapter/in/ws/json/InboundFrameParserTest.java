package dev.paraquiz.adapter.in.ws.json;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** NFR-3: every inbound frame is checked against the contract before it is mapped. */
class InboundFrameParserTest {

    private static final String TOKEN = "abcdefghijklmnopqrstuvwxyz012345";

    private final InboundFrameParser parser = new InboundFrameParser(WireJson.mapper(), new ContractSchemas());

    @Nested
    class ValidFrames {

        @Test
        void aValidCommandIsParsedWithItsIdAndPayload() {
            InboundFrame frame = parser.parse("""
                    {"type":"player:answer","id":7,"payload":{"pin":"123456","questionIndex":0,"choiceIndex":3}}""");
            assertThat(frame).isInstanceOfSatisfying(InboundFrame.Command.class, command -> {
                assertThat(command.type()).isEqualTo("player:answer");
                assertThat(command.id()).isEqualTo(7);
                assertThat(command.payload().get("choiceIndex").intValue()).isEqualTo(3);
            });
        }

        @Test
        void extraPayloadKeysAreAllowedLikeInZod() {
            InboundFrame frame = parser.parse("""
                    {"type":"host:start","id":1,"payload":{"pin":"123456","hostToken":"%s","x":1}}""".formatted(TOKEN));
            assertThat(frame).isInstanceOf(InboundFrame.Command.class);
        }

        @Test
        void aPongCarriesTheEchoedTime() {
            assertThat(parser.parse("{\"type\":\"sys:pong\",\"payload\":{\"t\":1733500000000}}"))
                    .isEqualTo(new InboundFrame.Pong(1733500000000L));
        }
    }

    @Nested
    class InvalidFrames {

        @ParameterizedTest
        @ValueSource(strings = {"", "nope", "[1,2]", "42", "null", "{\"type\":", "\"str\""})
        void garbageIsRejectedWithoutAnId(String text) {
            assertThat(parser.parse(text)).isInstanceOfSatisfying(
                    InboundFrame.Rejected.class, rejected -> assertThat(rejected.id()).isEmpty());
        }

        @Test
        void aQuestionIndexBeyondTheContractIsRejectedNotThrown() {
            // review R12: 2^40 used to pass the schema and blow up in the int mapping with an ERROR per frame
            assertThat(parser.parse("""
                    {"type":"player:answer","id":4,"payload":{"pin":"123456","questionIndex":1099511627776,"choiceIndex":0}}"""))
                    .isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> assertThat(r.id()).contains(4L));
        }

        @ParameterizedTest
        @ValueSource(strings = {"1e400", "99999999999999999999999", "1.5"})
        void aPongWithAnUnrepresentableTimeIsRejectedNotThrown(String t) {
            assertThat(parser.parse("{\"type\":\"sys:pong\",\"payload\":{\"t\":" + t + "}}"))
                    .isInstanceOf(InboundFrame.Rejected.class);
        }

        @Test
        void anUnknownTypeIsRejectedWithItsId() {
            assertThat(parser.parse("{\"type\":\"admin:drop\",\"id\":3,\"payload\":{}}"))
                    .isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> assertThat(r.id()).contains(3L));
        }

        @Test
        void aBadPayloadIsRejectedWithItsIdAndThePathOfTheProblem() {
            InboundFrame frame = parser.parse("""
                    {"type":"player:join","id":4,"payload":{"pin":"12x456","nickname":"Ann"}}""");
            assertThat(frame).isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> {
                assertThat(r.id()).contains(4L);
                assertThat(r.reason()).contains("pin");
            });
        }

        @Test
        void aChoiceOutsideTheContractRangeIsRejected() {
            assertThat(parser.parse("""
                    {"type":"player:answer","id":5,"payload":{"pin":"123456","questionIndex":0,"choiceIndex":4}}"""))
                    .isInstanceOf(InboundFrame.Rejected.class);
        }

        @Test
        void aCommandWithoutIdIsRejectedWithoutId() {
            assertThat(parser.parse("{\"type\":\"host:create\",\"payload\":{\"quizId\":\"q\"}}"))
                    .isEqualTo(new InboundFrame.Rejected(Optional.empty(), InboundFrameParser.MISSING_ID));
        }

        @Test
        void aNegativeOrFractionalIdIsNotAnId() {
            assertThat(parser.parse("{\"type\":\"host:create\",\"id\":-1,\"payload\":{\"quizId\":\"q\"}}"))
                    .isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> assertThat(r.id()).isEmpty());
            assertThat(parser.parse("{\"type\":\"host:create\",\"id\":1.5,\"payload\":{\"quizId\":\"q\"}}"))
                    .isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> assertThat(r.id()).isEmpty());
        }

        @Test
        void aMissingPayloadIsRejected() {
            assertThat(parser.parse("{\"type\":\"host:create\",\"id\":2}"))
                    .isInstanceOfSatisfying(InboundFrame.Rejected.class, r -> assertThat(r.id()).contains(2L));
        }

        @Test
        void aPongWithoutTimeIsRejected() {
            assertThat(parser.parse("{\"type\":\"sys:pong\",\"payload\":{}}")).isInstanceOf(InboundFrame.Rejected.class);
        }
    }

    @Test
    void theJavaCommandListMatchesTheContract() throws Exception {
        var schema = WireJson.mapper().readTree(getClass().getClassLoader()
                .getResourceAsStream(ContractSchemas.ROOT + ContractSchemas.CLIENT_MESSAGE));
        Set<String> types = new HashSet<>();
        schema.get("oneOf").forEach(branch -> types.add(branch.get("properties").get("type").get("const").stringValue()));
        Set<String> handled = new HashSet<>(InboundFrameParser.COMMANDS);
        handled.add(InboundFrameParser.PONG);
        assertThat(handled).isEqualTo(types);
    }

    @Test
    void schemaFileNamesFollowTheExportConvention() {
        assertThat(ContractSchemas.payloadSchema("host:kick")).isEqualTo("commands/host.kick.payload.json");
        assertThat(ContractSchemas.ackSchema("player:join")).isEqualTo("commands/player.join.ack.json");
        ContractSchemas schemas = new ContractSchemas();
        InboundFrameParser.COMMANDS.forEach(type -> {
            assertThat(schemas.exists(ContractSchemas.payloadSchema(type))).as(type).isTrue();
            assertThat(schemas.exists(ContractSchemas.ackSchema(type))).as(type).isTrue();
        });
    }
}
