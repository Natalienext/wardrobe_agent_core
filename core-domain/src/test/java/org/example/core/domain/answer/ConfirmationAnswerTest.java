package org.example.core.domain.answer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConfirmationAnswerTest {

    @Test
    void oneIsYes() {
        assertThat(ConfirmationAnswer.parse("1")).contains(new ConfirmationAnswer.Yes());
        assertThat(ConfirmationAnswer.parse(" 1 ")).contains(new ConfirmationAnswer.Yes());
    }

    @Test
    void twoIsNo() {
        assertThat(ConfirmationAnswer.parse("2")).contains(new ConfirmationAnswer.No());
    }

    @Test
    void otherTextIsEdit() {
        assertThat(ConfirmationAnswer.parse("цвет чёрный")).contains(new ConfirmationAnswer.Edit("цвет чёрный"));
        assertThat(ConfirmationAnswer.parse("3")).contains(new ConfirmationAnswer.Edit("3"));
    }

    @Test
    void emptyConfirmationIsAskedAgain() {
        assertThat(ConfirmationAnswer.parse("")).isEmpty();
        assertThat(ConfirmationAnswer.parse("  ")).isEmpty();
        assertThat(ConfirmationAnswer.parse(null)).isEmpty();
    }
}
