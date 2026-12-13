package org.example.core.domain.answer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.domain.Fixtures.assertCode;

import org.junit.jupiter.api.Test;

class HumanAnswerTest {

    @Test
    void parseCliAcceptsWordsAndDigits() {
        assertThat(HumanAnswer.parseCli("sent")).isEqualTo(HumanAnswer.SENT);
        assertThat(HumanAnswer.parseCli("retry")).isEqualTo(HumanAnswer.RETRY);
        assertThat(HumanAnswer.parseCli("skip")).isEqualTo(HumanAnswer.SKIP);
        assertThat(HumanAnswer.parseCli("1")).isEqualTo(HumanAnswer.SENT);
        assertThat(HumanAnswer.parseCli("2")).isEqualTo(HumanAnswer.RETRY);
        assertThat(HumanAnswer.parseCli("3")).isEqualTo(HumanAnswer.SKIP);
    }

    @Test
    void parseCliRejectsOtherWithCli004() {
        assertCode("CORE-CLI-004", () -> HumanAnswer.parseCli("yes"));
        assertCode("CORE-CLI-004", () -> HumanAnswer.parseCli(""));
        assertCode("CORE-CLI-004", () -> HumanAnswer.parseCli("4"));
    }

    @Test
    void parseChatAcceptsOnlyDigits() {
        assertThat(HumanAnswer.parseChat("1")).isEqualTo(new HumanAnswer.ChatReply.Answered(HumanAnswer.SENT));
        assertThat(HumanAnswer.parseChat("2")).isEqualTo(new HumanAnswer.ChatReply.Answered(HumanAnswer.RETRY));
        assertThat(HumanAnswer.parseChat("3")).isEqualTo(new HumanAnswer.ChatReply.Answered(HumanAnswer.SKIP));
    }

    @Test
    void emptyChatAnswerIsLater() {
        assertThat(HumanAnswer.parseChat("")).isEqualTo(new HumanAnswer.ChatReply.Later());
    }

    @Test
    void wordsInChatAreInvalid() {
        assertThat(HumanAnswer.parseChat("sent")).isEqualTo(new HumanAnswer.ChatReply.Invalid());
        assertThat(HumanAnswer.parseChat("дошло")).isEqualTo(new HumanAnswer.ChatReply.Invalid());
        assertThat(HumanAnswer.parseChat("4")).isEqualTo(new HumanAnswer.ChatReply.Invalid());
    }
}
