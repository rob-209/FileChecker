package com.integrity.service;

import com.integrity.model.FileMetadata;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.InvalidPathException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class BaselineChecks {
    static final int MAX_ENTRIES = 100_000;
    private static final Pattern HEX = Pattern.compile("[0-9a-fA-F]{64}");

    static void requireKey(String key) throws IOException {
        if (key == null || key.isBlank()) throw new IOException("Введите ключ HMAC");
    }

    static void validate(List<FileMetadata> files) throws IOException {
        if (files == null || files.size() > MAX_ENTRIES) throw new IOException("Недопустимый список файлов");
        Set<String> names = new HashSet<>();
        int index = 0;
        for (FileMetadata f : files) {
            index++;
            if (f == null || !safePath(f.getRelativePath()) || !names.add(f.getRelativePath())
                    || f.getSize() < 0 || f.getLastModified() < 0
                    || f.getSha256Hash() == null || !HEX.matcher(f.getSha256Hash()).matches()) {
                throw new IOException("Некорректная или повторная запись эталона №" + index);
            }
        }
    }

    private static boolean safePath(String name) {
        if (name == null || name.isBlank() || name.contains("\\") || name.contains(":")
                || name.chars().anyMatch(Character::isISOControl)) return false;
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        try {
            return !Path.of(name).isAbsolute();
        } catch (InvalidPathException ex) {
            return false;
        }
    }

    static byte[] sign(byte[] payload, String key) throws IOException {
        requireKey(key);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (GeneralSecurityException e) {
            throw new IOException("Ошибка вычисления HMAC-SHA256", e);
        }
    }

    static void authenticate(byte[] payload, String key, String tag) throws IOException {
        if (tag == null || !HEX.matcher(tag).matches()
                || !MessageDigest.isEqual(sign(payload, key), HexFormat.of().parseHex(tag))) {
            throw new IOException("[SIGNATURE_INVALID] Эталон отклонён. Проверьте ключ и подпись HMAC.");
        }
    }
}
