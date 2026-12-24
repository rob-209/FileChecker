package com.integrity.service;

import com.integrity.model.FileMetadata;
import com.integrity.model.VerificationReport;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.BiConsumer;
import java.util.*;

public class IntegrityService {

    private final HashService hashService;

    public IntegrityService(HashService hashService) {
        this.hashService = hashService;
    }

    public List<FileMetadata> generateBaseline(Path rootDir) throws IOException {
        return generateBaseline(rootDir, Set.of());
    }

    public List<FileMetadata> generateBaseline(Path rootDir, Set<String> excludedExtensions) throws IOException {
        return generateBaseline(rootDir, excludedExtensions, (done, total) -> {});
    }

    public List<FileMetadata> generateBaseline(Path directory, Set<String> extensions,
                                               BiConsumer<Integer, Integer> progress) throws IOException {
        if (Files.isSymbolicLink(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Выберите каталог без символической ссылки");
        Path root = directory.toRealPath();
        Set<String> filters = Extensions.normalize(extensions);
        List<Path> paths = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Files.walkFileTree(root, Set.of(), 64, new SimpleFileVisitor<Path>() {
            private int count;

            private FileVisitResult checkLimit() throws IOException {
                checkCancellation();
                if (++count > BaselineChecks.MAX_ENTRIES) throw new IOException("Более 100 000 объектов");
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.toRealPath().startsWith(root)) throw new IOException("Выход за пределы каталога");
                return checkLimit();
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                checkLimit();
                if (!attrs.isRegularFile()) {
                    errors.add(file + (attrs.isDirectory() ? " (глубина обхода)" : " (ссылка или особый файл)"));
                } else if (!Extensions.excluded(file.getFileName().toString(), filters)) {
                    paths.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path path, IOException e) throws IOException {
                errors.add(path + " — " + e.getMessage());
                return checkLimit();
            }

            @Override
            public FileVisitResult postVisitDirectory(Path path, IOException e) {
                if (e != null) errors.add(path + " — " + e.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });

        List<FileMetadata> result = new ArrayList<>();
        int done = 0;
        for (Path file : paths) {
            checkCancellation();
            try {
                if (!file.toRealPath().equals(file)) throw new IOException("Путь изменился");
                var before = attributes(file);
                if (!before.isRegularFile() || before.size() > HashService.MAX_SIZE)
                    throw new IOException("Недопустимый тип или размер больше 4 ГиБ");
                String hash = hashService.calculateSha256(file);
                var after = attributes(file);
                if (before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())
                        || !Objects.equals(before.fileKey(), after.fileKey()) || !after.isRegularFile())
                    throw new IOException("Файл изменился при чтении");
                String name = root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
                result.add(new FileMetadata(name, before.size(), before.lastModifiedTime().toMillis(), hash));
            } catch (IOException e) {
                checkCancellation();
                errors.add(file + " — " + e.getMessage());
            }
            progress.accept(++done, paths.size());
        }
        if (!errors.isEmpty()) {
            throw new IOException("Обход неполный. Ошибок " + errors.size() + ". "
                    + String.join(", ", errors.subList(0, Math.min(10, errors.size()))));
        }
        BaselineChecks.validate(result);
        return result;
    }

    private static BasicFileAttributes attributes(Path file) throws IOException {
        return Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static void checkCancellation() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Сканирование отменено");
    }

    public VerificationReport verify(Path rootDir, List<FileMetadata> baseline) throws IOException {
        return verify(rootDir, baseline, Set.of());
    }

    public VerificationReport verify(Path rootDir, List<FileMetadata> baseline, Set<String> excludedExtensions) throws IOException {
        return verify(rootDir, baseline, excludedExtensions, (done, total) -> {});
    }

    public VerificationReport verify(Path rootDir, List<FileMetadata> baseline, Set<String> excludedExtensions,
                                     BiConsumer<Integer, Integer> progress) throws IOException {
        BaselineChecks.validate(baseline);
        List<FileMetadata> currentFiles = generateBaseline(rootDir, excludedExtensions, progress);

        Map<String, FileMetadata> baselineMap = new TreeMap<>();
        for (FileMetadata meta : baseline) {
            baselineMap.put(meta.getRelativePath(), meta);
        }

        Map<String, FileMetadata> currentMap = new TreeMap<>();
        for (FileMetadata meta : currentFiles) {
            currentMap.put(meta.getRelativePath(), meta);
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
                boolean hashChanged = !baselineFile.getSha256Hash().equalsIgnoreCase(currentFile.getSha256Hash());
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

}
