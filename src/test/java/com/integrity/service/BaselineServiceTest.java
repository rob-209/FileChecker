package com.integrity.service;

import com.integrity.model.FileMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BaselineServiceTest {
    @TempDir Path dir;
    private final BaselineService service = new BaselineService();
    private final String key = UUID.randomUUID().toString();
    private final FileMetadata row = new FileMetadata("a.txt", 1, 2, "a".repeat(64));

    @Test void roundTripAndReplace() throws IOException {
        Path file = dir.resolve("base.json");
        service.saveBaseline(List.of(), file, key);
        assertTrue(service.loadBaselineWithVerification(file, key).isEmpty());
        service.saveBaseline(List.of(row), file, key);
        var loaded = service.loadBaselineWithVerification(file, key);
        assertEquals(1, loaded.size());
        assertEquals(row.getRelativePath(), loaded.get(0).getRelativePath());
        assertEquals(row.getSha256Hash(), loaded.get(0).getSha256Hash());
        assertThrows(IOException.class, () -> service.loadBaselineWithVerification(file, key + "x"));
        assertThrows(IOException.class, () -> service.loadBaselineWithVerification(file, " "));
    }

    @Test void rejectsTampering() throws IOException {
        Path file = dir.resolve("base.json");
        service.saveBaseline(List.of(row), file, key);
        Files.writeString(file, Files.readString(file).replace("a.txt", "b.txt"));
        IOException ex = assertThrows(IOException.class, () -> service.loadBaselineWithVerification(file, key));
        assertTrue(ex.getMessage().contains("SIGNATURE_INVALID"));
    }

    @Test void rejectsMalformedAndUnsigned() throws IOException {
        Path file = dir.resolve("base.json");
        service.saveBaseline(List.of(row), file, key);
        String valid = Files.readString(file);
        for (String data : List.of("", "{", "[]", "{\"entries\":[]}", valid + " {}",
                valid.replace("a.txt", "../a"), valid.replace("\"size\":1", "\"size\":null"),
                valid.replace("\"size\":1", "\"size\":1,\"size\":1"),
                valid.replace("\"lastModified\":2", "\"lastModified\":\"2\""),
                valid.replace("\"" + row.getSha256Hash() + "\"", "null"))) {
            assertNotEquals(valid, data);
            Files.writeString(file, data);
            assertThrows(IOException.class, () -> service.loadBaselineWithVerification(file, key));
        }
    }

    @Test void invalidInputPreservesOldFile() throws IOException {
        Path file = dir.resolve("base.json");
        service.saveBaseline(List.of(row), file, key);
        String before = Files.readString(file);
        assertThrows(IOException.class, () -> service.saveBaseline(List.of(), file, " "));
        assertThrows(IOException.class, () -> service.saveBaseline(List.of(row, row), file, key));
        assertEquals(before, Files.readString(file));
    }
}
