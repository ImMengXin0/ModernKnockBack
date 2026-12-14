package cn.mx.modernkb.loader;

import java.io.IOException;

/** Operator-facing messages. Never echo a raw response body or a signed redirect URL. */
final class LoaderProblem extends IOException {
    private final String chinese;

    LoaderProblem(String english, String chinese) {
        super(english);
        this.chinese = chinese;
    }

    String message(boolean zh) {
        return zh ? chinese : getMessage();
    }
}
