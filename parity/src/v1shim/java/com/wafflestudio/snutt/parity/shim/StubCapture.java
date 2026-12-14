package com.wafflestudio.snutt.parity.shim;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * stub 호출 기록. cutover lab이 v1 서버가 보낸 메일(인증 코드)과 푸시(payload, url_scheme)를 읽으려고 쓴다.
 * 인자를 리플렉션으로 JSON으로 바꿔 {@code parity.capture-url}에 비동기 POST한다. 실패해도 v1 요청에는 영향이 없다.
 * Kotlin suspend 함수의 마지막 인자(Continuation)는 뺀다.
 */
final class StubCapture {
    private static volatile String url;
    private static volatile HttpClient client;

    private StubCapture() {}

    static void configure(String captureUrl) {
        url = captureUrl;
        if (captureUrl != null && client == null) {
            client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        }
    }

    static void record(Method method, Object[] args) {
        String target = url;
        if (target == null) {
            return;
        }
        try {
            StringBuilder out = new StringBuilder();
            out.append("{\"at\":");
            string(out, Instant.now().toString());
            out.append(",\"class\":");
            string(out, method.getDeclaringClass().getName());
            out.append(",\"method\":");
            string(out, method.getName());
            out.append(",\"args\":[");
            boolean first = true;
            if (args != null) {
                for (Object arg : args) {
                    if (isContinuation(arg)) {
                        continue;
                    }
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    write(out, arg, 0, new IdentityHashMap<>());
                }
            }
            out.append("]}");
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(target))
                            .timeout(Duration.ofSeconds(5))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(out.toString()))
                            .build();
            client.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        } catch (RuntimeException e) {
            System.err.println("parity shim capture 실패: " + e);
        }
    }

    private static void write(StringBuilder out, Object value, int depth, IdentityHashMap<Object, Boolean> seen) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof CharSequence || value instanceof Character || value instanceof Enum<?>) {
            string(out, value instanceof Enum<?> e ? e.name() : value.toString());
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long || value instanceof Short
                || value instanceof Byte || value instanceof java.math.BigInteger || value instanceof java.math.BigDecimal) {
            out.append(value);
        } else if ((value instanceof Double d && !d.isInfinite() && !d.isNaN())
                || (value instanceof Float f && !f.isInfinite() && !f.isNaN())) {
            out.append(value);
        } else if (depth > 8 || seen.containsKey(value)) {
            string(out, String.valueOf(value));
        } else if (value instanceof Map<?, ?> map) {
            seen.put(value, true);
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                string(out, String.valueOf(entry.getKey()));
                out.append(':');
                write(out, entry.getValue(), depth + 1, seen);
            }
            out.append('}');
            seen.remove(value);
        } else if (value instanceof Collection<?> || value.getClass().isArray()) {
            seen.put(value, true);
            out.append('[');
            Iterable<?> items = value instanceof Collection<?> c ? c : arrayItems(value);
            boolean first = true;
            for (Object item : items) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(out, item, depth + 1, seen);
            }
            out.append(']');
            seen.remove(value);
        } else if (value.getClass().getName().startsWith("java.")) {
            string(out, value.toString());
        } else {
            seen.put(value, true);
            out.append('{');
            boolean first = true;
            for (Class<?> type = value.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                        continue;
                    }
                    Object fieldValue;
                    try {
                        field.setAccessible(true);
                        fieldValue = field.get(value);
                    } catch (RuntimeException | IllegalAccessException e) {
                        continue;
                    }
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    string(out, field.getName());
                    out.append(':');
                    write(out, fieldValue, depth + 1, seen);
                }
            }
            out.append('}');
            seen.remove(value);
        }
    }

    /** Kotlin suspend 함수가 마지막 인자로 받는 Continuation(이름이 `...$sendMail$1` 같은 익명 클래스다). */
    private static boolean isContinuation(Object arg) {
        if (arg == null) {
            return false;
        }
        for (Class<?> type = arg.getClass(); type != null; type = type.getSuperclass()) {
            for (Class<?> implemented : type.getInterfaces()) {
                if (implemented.getName().equals("kotlin.coroutines.Continuation")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Iterable<Object> arrayItems(Object array) {
        java.util.List<Object> items = new java.util.ArrayList<>();
        for (int i = 0; i < Array.getLength(array); i++) {
            items.add(Array.get(array, i));
        }
        return items;
    }

    private static void string(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
