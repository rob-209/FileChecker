package com.integrity.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.integrity.model.FileMetadata;
import com.integrity.model.SignedBaseline;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public class BaselineService {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final ObjectMapper mapper = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private List<FileMetadata> sorted(List<FileMetadata> files) throws IOException {
        BaselineChecks.validate(files);
        return files.stream().sorted(Comparator.comparing(FileMetadata::getRelativePath)).toList();
    }

    public void saveBaseline(List<FileMetadata> files, Path destination, String key) throws IOException {
        BaselineChecks.requireKey(key);
        var entries = sorted(files);
        byte[] payload = mapper.writeValueAsBytes(entries);
        if (payload.length > MAX_BYTES) throw new IOException("Эталон слишком большой");
        String tag = HexFormat.of().formatHex(BaselineChecks.sign(payload, key));
        byte[] json = mapper.writeValueAsBytes(new SignedBaseline(entries, tag));
        if (json.length > MAX_BYTES) throw new IOException("Эталон превышает 32 МиБ");

        Path target = destination.toAbsolutePath();
        Path temp = Files.createTempFile(target.getParent(), ".baseline-", ".tmp");
        try {
            Files.write(temp, json);
            if (Thread.currentThread().isInterrupted()) throw new IOException("Операция отменена");
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public List<FileMetadata> loadBaselineWithVerification(Path source, String key) throws IOException {
        BaselineChecks.requireKey(key);
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Выберите обычный JSON-файл без символической ссылки");
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = input.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) throw new IOException("Эталон превышает 32 МиБ");
            JsonNode root = mapper.readTree(data);
            if (root == null || !root.isObject() || !root.path("hmacSha256").isTextual())
                throw new IOException("[SIGNATURE_INVALID] Требуется подписанный JSON-эталон");
            JsonNode rows = root.path("entries");
            if (root.size() != 2 || !rows.isArray() || rows.size() > BaselineChecks.MAX_ENTRIES)
                throw new IOException("Неверная структура JSON-эталона");
            List<FileMetadata> files = new ArrayList<>();
            for (JsonNode row : rows) {
                JsonNode size = row.path("size");
                JsonNode time = row.path("lastModified");
                if (!row.isObject() || row.size() != 4 || !row.path("relativePath").isTextual()
                        || !row.path("sha256Hash").isTextual() || !size.isIntegralNumber()
                        || !size.canConvertToLong() || !time.isIntegralNumber() || !time.canConvertToLong())
                    throw new IOException("Неверные поля записи №" + (files.size() + 1));
                files.add(new FileMetadata(row.get("relativePath").textValue(), size.longValue(),
                        time.longValue(), row.get("sha256Hash").textValue()));
            }
            var entries = sorted(files);
            BaselineChecks.authenticate(mapper.writeValueAsBytes(entries), key, root.get("hmacSha256").textValue());
            return entries;
        } catch (JsonProcessingException e) {
            throw new IOException("Не удалось разобрать JSON эталона", e);
        }
    }
}
