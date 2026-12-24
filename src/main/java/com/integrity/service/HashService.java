package com.integrity.service;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public class HashService {

    static final long MAX_SIZE = 4L << 30;
    private static final String ALGORITHM = "SHA-256";
    private static final int BUFFER_SIZE = 8192;


    public String calculateSha256(Path filePath) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(ALGORITHM);


            try (BufferedInputStream bis = new BufferedInputStream(Files.newInputStream(filePath, java.nio.file.LinkOption.NOFOLLOW_LINKS), BUFFER_SIZE)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                long total = 0;
                int bytesRead;
                while ((bytesRead = bis.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Отменено");
                    total += bytesRead;
                    if (total > MAX_SIZE) throw new IOException("Размер больше 4 ГиБ");
                    digest.update(buffer, 0, bytesRead);
                }
            }

            return bytesToHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("Криптографический алгоритм " + ALGORITHM + " не поддерживается системой", e);
        }
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder hexString = new StringBuilder(2 * bytes.length);
        for (byte b : bytes) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                hexString.append('0');
            }
            hexString.append(hex);
        }
        return hexString.toString();
    }
}