package com.haucheng.erp.utils;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Predicate;

public final class BusinessCodeGenerator {
    private static final int MAX_SUFFIX = 10_000;

    private BusinessCodeGenerator() {
    }

    public static String temporary(String prefix) {
        return "TMP-" + prefix + "-" + UUID.randomUUID().toString()
                .replace("-", "").toUpperCase(Locale.ROOT);
    }

    public static String unique(String prefix, Long id, Predicate<String> exists) {
        if (id == null || id < 1) throw new IllegalArgumentException("生成业务编码需要有效主键");
        String base = prefix + String.format(Locale.ROOT, "%06d", id);
        for (int suffix = 0; suffix < MAX_SUFFIX; suffix++) {
            String candidate = suffix == 0 ? base : base + "-" + (suffix + 1);
            if (!exists.test(candidate)) return candidate;
        }
        throw new IllegalStateException("无法生成不重复的业务编码");
    }
}
