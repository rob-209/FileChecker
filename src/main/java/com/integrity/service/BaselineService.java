package com.integrity.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.integrity.model.FileMetadata;
import com.integrity.model.SignedBaseline;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

public class BaselineService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    // Ключ можно вынести в конфиг или задавать в UI; для учебного проекта берём дефолтный при пустом вводе
    private static final String DEFAULT_SECRET_KEY = "coursework-fim-default-hmac-key";

    private final ObjectMapper objectMapper;

    public BaselineService() {
        this.objectMapper = new ObjectMapper();
        this.objectMapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public record LoadedBaseline(List<FileMetadata> entries, boolean signatureValid, boolean signed) {
    }

    public void saveBaseline(List<FileMetadata> baseline, Path destination) throws IOException {
        saveBaseline(baseline, destination, DEFAULT_SECRET_KEY);
    }

    public void saveBaseline(List<FileMetadata> baseline, Path destination, String secretKey) throws IOException {
        String effectiveKey = resolveKey(secretKey);
        List<FileMetadata> sorted = baseline.stream()
                .sorted(Comparator.comparing(FileMetadata::getRelativePath, Comparator.nullsFirst(String::compareTo)))
                .toList();

        String signature = computeHmac(sorted, effectiveKey);
        SignedBaseline signedBaseline = new SignedBaseline(sorted, signature);
        objectMapper.writeValue(destination.toFile(), signedBaseline);
    }

    public LoadedBaseline loadBaselineWithVerification(Path source, String secretKey) throws IOException {
        String effectiveKey = resolveKey(secretKey);
        var rootNode = objectMapper.readTree(source.toFile());

        // Поддержка нового подписанного формата
        if (rootNode.isObject() && rootNode.has("entries")) {
            SignedBaseline signed = objectMapper.treeToValue(rootNode, SignedBaseline.class);
            List<FileMetadata> entries = signed.getEntries() != null ? signed.getEntries() : List.of();
            List<FileMetadata> sorted = entries.stream()
                    .sorted(Comparator.comparing(FileMetadata::getRelativePath, Comparator.nullsFirst(String::compareTo)))
                    .toList();

            String expectedHmac = computeHmac(sorted, effectiveKey);
            String actualHmac = signed.getHmacSha256() != null ? signed.getHmacSha256() : "";

            boolean valid = MessageDigest.isEqual(
                    expectedHmac.getBytes(StandardCharsets.UTF_8),
                    actualHmac.getBytes(StandardCharsets.UTF_8)
            );
            return new LoadedBaseline(entries, valid, true);
        }

        // Запасной вариант для старого формата JSON (массив FileMetadata без подписи)
        List<FileMetadata> legacyList = objectMapper.readValue(
                source.toFile(),
                new TypeReference<List<FileMetadata>>() {}
        );
        return new LoadedBaseline(legacyList, false, false);
    }

    public List<FileMetadata> loadBaseline(Path source) throws IOException {
        return loadBaselineWithVerification(source, DEFAULT_SECRET_KEY).entries();
    }

    private String computeHmac(List<FileMetadata> entries, String key) throws IOException {
        try {
            byte[] payload = objectMapper.writeValueAsBytes(entries);
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(keySpec);
            byte[] rawHmac = mac.doFinal(payload);
            return HexFormat.of().formatHex(rawHmac);
        } catch (GeneralSecurityException e) {
            throw new IOException("Ошибка вычисления HMAC-SHA256", e);
        }
    }

    private String resolveKey(String secretKey) {
        return (secretKey == null || secretKey.isBlank()) ? DEFAULT_SECRET_KEY : secretKey.trim();
    }
}