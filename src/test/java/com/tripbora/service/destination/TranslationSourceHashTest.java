package com.tripbora.service.destination;

import com.tripbora.service.wikidata.WikidataRegistrationService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/** 이미 DB에 저장된 원문 해시와 계속 비교되므로 계산 결과 자체를 고정한다. */
class TranslationSourceHashTest {
    private static final String TWO_LINES = "57833f452d3a9817203859745794db6f836b6d08db241273ac81b4f35b10909c";

    @ParameterizedTest
    @CsvSource({
            "'', e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            "The Eiffel Tower is a tower in Paris., bb4c6d762a07b7ece4c41c98300feb9e8528dc9452131220f0433f47d3332078",
            "에펠탑은 파리에 있는 철탑이다.\\n1889년에 세웠다., " + TWO_LINES,
            "에펠탑은 파리에 있는 철탑이다.\\r\\n1889년에 세웠다., " + TWO_LINES,
            "에펠탑은 파리에 있는 철탑이다.\\r1889년에 세웠다., " + TWO_LINES
    })
    void theStoredHashIsUtf8WithNormalizedLineBreaksAndTheOldEntryPointKeepsTheSameResult(String escaped, String hash) {
        String text = escaped.translateEscapes();

        assertThat(HexFormat.of().formatHex(TranslationSourceHash.sha256(text))).isEqualTo(hash);
        assertThat(WikidataRegistrationService.sha256(text)).isEqualTo(TranslationSourceHash.sha256(text));
    }
}
