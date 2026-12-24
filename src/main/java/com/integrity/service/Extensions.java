package com.integrity.service;

import java.util.*;

public final class Extensions {
    public static Set<String> normalize(Collection<String> values) {
        Set<String> result = new TreeSet<>();
        for (String value : values) {
            String ext = value.strip().toLowerCase(Locale.ROOT);
            if (!ext.isEmpty()) result.add(ext.startsWith(".") ? ext : "." + ext);
        }
        return Collections.unmodifiableSet(result);
    }

    public static boolean excluded(String name, Set<String> normalized) {
        String lower = name.toLowerCase(Locale.ROOT);
        return normalized.stream().anyMatch(lower::endsWith);
    }
}
