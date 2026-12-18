package com.integrity.service;

import com.integrity.model.FileMetadata;
import com.integrity.model.VerificationReport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

public class IntegrityService {

    private final HashService hashService;

    public IntegrityService(HashService hashService) {
        this.hashService = hashService;
    }

    public List<FileMetadata> generateBaseline(Path rootDir) throws IOException {
        return generateBaseline(rootDir, Set.of());
    }

    public List<FileMetadata> generateBaseline(Path rootDir, Set<String> excludedExtensions) throws IOException {
        List<FileMetadata> baseline = new ArrayList<>();
        Path absRootDir = rootDir.toAbsolutePath().normalize();
        Set<String> normalizedExts = normalizeExtensions(excludedExtensions);

        try (Stream<Path> paths = Files.walk(absRootDir)) {
            List<Path> files = paths
                    .filter(Files::isRegularFile)
                    .filter(p -> !hasExcludedExtension(p, normalizedExts))
                    .toList();

            for (Path file : files) {
                Path absFile = file.toAbsolutePath().normalize();
                String relativePath = absRootDir.relativize(absFile).toString().replace("\\", "/");

                long size = Files.size(absFile);
                long lastModified = Files.getLastModifiedTime(absFile).toMillis();
                String hash = hashService.calculateSha256(absFile);

                baseline.add(new FileMetadata(relativePath, size, lastModified, hash));
            }
        }
        return baseline;
    }

    public VerificationReport verify(Path rootDir, List<FileMetadata> baseline) throws IOException {
        return verify(rootDir, baseline, Set.of());
    }

    public VerificationReport verify(Path rootDir, List<FileMetadata> baseline, Set<String> excludedExtensions) throws IOException {
        List<FileMetadata> currentFiles = generateBaseline(rootDir, excludedExtensions);

        Map<String, FileMetadata> baselineMap = new HashMap<>();
        for (FileMetadata meta : baseline) {
            baselineMap.put(meta.getRelativePath().replace("\\", "/").trim(), meta);
        }

        Map<String, FileMetadata> currentMap = new HashMap<>();
        for (FileMetadata meta : currentFiles) {
            currentMap.put(meta.getRelativePath().replace("\\", "/").trim(), meta);
        }

        List<FileMetadata> modified = new ArrayList<>();
        List<FileMetadata> added = new ArrayList<>();
        List<String> deleted = new ArrayList<>();

        for (Map.Entry<String, FileMetadata> entry : currentMap.entrySet()) {
            String path = entry.getKey();
            FileMetadata currentFile = entry.getValue();

            if (!baselineMap.containsKey(path)) {
                added.add(currentFile);
            } else {
                FileMetadata baselineFile = baselineMap.get(path);
                boolean hashChanged = !baselineFile.getSha256Hash().equals(currentFile.getSha256Hash());
                boolean sizeChanged = baselineFile.getSize() != currentFile.getSize();

                if (hashChanged || sizeChanged) {
                    modified.add(currentFile);
                }
            }
        }

        for (String path : baselineMap.keySet()) {
            if (!currentMap.containsKey(path)) {
                deleted.add(path);
            }
        }

        return new VerificationReport(modified, added, deleted);
    }

    private Set<String> normalizeExtensions(Set<String> extensions) {
        if (extensions == null || extensions.isEmpty()) {
            return Set.of();
        }
        Set<String> result = new HashSet<>();
        for (String ext : extensions) {
            if (ext != null && !ext.isBlank()) {
                String cleaned = ext.trim().toLowerCase();
                if (!cleaned.startsWith(".")) {
                    cleaned = "." + cleaned;
                }
                result.add(cleaned);
            }
        }
        return result;
    }

    private boolean hasExcludedExtension(Path file, Set<String> normalizedExts) {
        if (normalizedExts.isEmpty()) {
            return false;
        }
        String fileName = file.getFileName().toString().toLowerCase();
        for (String ext : normalizedExts) {
            if (fileName.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }
}