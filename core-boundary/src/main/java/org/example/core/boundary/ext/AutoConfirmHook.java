package org.example.core.boundary.ext;

/** {@code CORE_AUTO_CONFIRM=1}: отвечает «1» за пользователя, с пометкой {@code auto} (тесты и матрица). */
public class AutoConfirmHook implements BeforeCallHook {

    @Override
    public HookDecision before(PendingCall call) {
        return new HookDecision.Proceed("1", true);
    }
}
