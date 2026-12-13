package org.example.core.domain.answer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class DialogAnswerTest {

    private static final List<String> OPTIONS = List.of("бежевый", "чёрный");

    @Test
    void optionDigitIsReplacedWithOptionText() {
        DialogAnswer answer = DialogAnswer.parse("1", OPTIONS).orElseThrow();

        assertThat(answer.raw()).isEqualTo("1");
        assertThat(answer.option()).contains("бежевый");
        assertThat(DialogAnswer.parse("2", OPTIONS).orElseThrow().option()).contains("чёрный");
    }

    @Test
    void digitOutsideOptionsIsFreeText() {
        assertThat(DialogAnswer.parse("3", OPTIONS).orElseThrow().option()).isEmpty();
        assertThat(DialogAnswer.parse("0", OPTIONS).orElseThrow().option()).isEmpty();
        assertThat(DialogAnswer.parse("1", List.of()).orElseThrow().option()).isEmpty();
    }

    @Test
    void freeTextHasNoOption() {
        DialogAnswer answer = DialogAnswer.parse("песочный", OPTIONS).orElseThrow();

        assertThat(answer.raw()).isEqualTo("песочный");
        assertThat(answer.option()).isEqualTo(Optional.empty());
    }

    @Test
    void emptyAnswerIsAskedAgain() {
        assertThat(DialogAnswer.parse("", OPTIONS)).isEmpty();
        assertThat(DialogAnswer.parse(" ", OPTIONS)).isEmpty();
    }
}
