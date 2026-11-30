package io.affectedtests.playground;

import java.util.Collection;

final class Json {

    private final StringBuilder out = new StringBuilder("{");
    private boolean first = true;

    static String quote(String value) {
        StringBuilder b = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }

    static String array(Collection<String> values) {
        StringBuilder b = new StringBuilder("[");
        boolean separate = false;
        for (String value : values) {
            if (separate) {
                b.append(',');
            }
            b.append(quote(value));
            separate = true;
        }
        return b.append(']').toString();
    }

    Json raw(String key, String json) {
        if (!first) {
            out.append(',');
        }
        first = false;
        out.append(quote(key)).append(':').append(json);
        return this;
    }

    Json string(String key, String value) {
        return raw(key, quote(value));
    }

    Json bool(String key, boolean value) {
        return raw(key, Boolean.toString(value));
    }

    Json number(String key, long value) {
        return raw(key, Long.toString(value));
    }

    Json strings(String key, Collection<String> values) {
        return raw(key, array(values));
    }

    String build() {
        return out + "}";
    }
}
