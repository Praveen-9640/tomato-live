package com.tomato.live.support;

import java.util.Locale;

public enum Intent {
    WHERE, LATE, WHEN, STATUS, UNSUPPORTED;

    public static Intent of(String question) {
        String q = question.toLowerCase(Locale.ROOT);
        if (q.matches("(?s).*\\b(why|late|delay|delayed|slow)\\b.*")) {
            return LATE;
        }
        if (q.matches("(?s).*\\b(when|eta|how long|arrive|arrival)\\b.*")) {
            return WHEN;
        }
        if (q.matches("(?s).*\\bwhere\\b.*")) {
            return WHERE;
        }
        if (q.matches("(?s).*\\b(happening|status|going on|update)\\b.*")) {
            return STATUS;
        }
        return UNSUPPORTED;
    }
}
