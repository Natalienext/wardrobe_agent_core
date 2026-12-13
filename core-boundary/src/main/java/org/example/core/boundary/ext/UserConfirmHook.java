package org.example.core.boundary.ext;

import java.util.Optional;

import org.example.core.boundary.port.UserPort;
import org.example.core.domain.answer.ConfirmationAnswer;

/** Подтверждение в терминале: {@code 1} — да, {@code 2} — нет, иной текст — правка; пустой ответ — вопрос снова. */
public class UserConfirmHook implements BeforeCallHook {

    private final UserPort user;

    public UserConfirmHook(UserPort user) {
        this.user = user;
    }

    @Override
    public HookDecision before(PendingCall call) {
        while (true) {
            String raw = user.ask(call.shown());
            Optional<ConfirmationAnswer> answer = ConfirmationAnswer.parse(raw);
            if (answer.isPresent()) {
                String text = raw.strip();
                return switch (answer.get()) {
                    case ConfirmationAnswer.Yes yes -> new HookDecision.Proceed(text, false);
                    case ConfirmationAnswer.No no -> new HookDecision.Refuse(text);
                    case ConfirmationAnswer.Edit edit -> new HookDecision.Edit(edit.text());
                };
            }
        }
    }
}
