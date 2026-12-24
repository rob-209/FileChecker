package com.integrity.service;

import com.integrity.model.FileMetadata;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class CoreScenarios {
    private final IntegrityService service = new IntegrityService(new HashService());
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    interface Operation { void run() throws IOException; }

    private static void rejected(Operation action) throws IOException {
        try {
            action.run();
            throw new AssertionError("Ожидался отказ");
        } catch (IOException expected) {
            check(expected.getMessage() != null, "Нет описания ошибки");
        }
    }

    void changes(Path dir) throws IOException {
        Path sub = Files.createDirectory(dir.resolve("вложенная"));
        Path first = Files.writeString(sub.resolve("a.txt"), "abc");
        Path second = Files.createFile(dir.resolve("old"));
        var files = service.generateBaseline(dir);
        check(files.size() == 2 && files.stream().anyMatch(f -> f.getSha256Hash().equals(ABC)), "SHA-256");
        check(!service.verify(dir, files).hasChanges(), "Неизменённый набор");
        Files.writeString(first, "xyz");
        Files.delete(second);
        Files.createFile(dir.resolve("new"));
        var result = service.verify(dir, files);
        check(result.getModifiedFiles().size() == 1 && result.getModifiedFiles().get(0)
                .getRelativePath().equals("вложенная/a.txt"), "Изменение");
        check(result.getDeletedFiles().equals(List.of("old")), "Удаление");
        check(result.getAddedFiles().size() == 1 && result.getAddedFiles().get(0)
                .getRelativePath().equals("new"), "Добавление");
    }

    void filters(Path dir) throws IOException {
        Files.createFile(dir.resolve("a.TmP"));
        Files.createFile(dir.resolve("attemptmp"));
        for (String extension : List.of("tmp", " .TMP ")) {
            var files = service.generateBaseline(dir, Set.of(extension));
            check(files.size() == 1 && files.get(0).getRelativePath().equals("attemptmp"), "Расширение");
        }
    }

    void large(Path dir) throws IOException {
        for (int i = 0; i < 2000; i++) Files.writeString(dir.resolve("file-" + i), "test" + i);
        int[] counter = {0};
        var files = service.generateBaseline(dir, Set.of(), (done, total) ->
                check(done == ++counter[0] && total == 2000, "Прогресс"));
        check(counter[0] == 2000 && files.size() == 2000 && !service.verify(dir, files).hasChanges(), "Размер");
    }

    void link(Path dir) throws IOException {
        Path root = Files.createDirectory(dir.resolve("root"));
        Path outside = Files.writeString(dir.resolve("outside"), "abc");
        Files.createSymbolicLink(root.resolve("link"), outside.toAbsolutePath());
        rejected(() -> service.generateBaseline(root));
        rejected(() -> service.verify(root, List.of()));
    }

    void errors(Path dir) throws IOException {
        Files.createFile(dir.resolve("ok"));
        Files.createFile(dir.resolve("bad"));
        Set<String> visited = new HashSet<>();
        var faulty = new IntegrityService(new HashService() {
            @Override public String calculateSha256(Path file) throws IOException {
                visited.add(file.getFileName().toString());
                if (file.endsWith("bad")) throw new AccessDeniedException(file.toString());
                return super.calculateSha256(file);
            }
        });
        rejected(() -> faulty.generateBaseline(dir));
        check(visited.size() == 2, "Обход после ошибки");
    }

    void validation() throws IOException {
        for (String name : List.of("../a", "/abc", "a/../b", "C:/file", "a\\b", "a//b", "")) {
            rejected(() -> BaselineChecks.validate(List.of(new FileMetadata(name, 1, 0, ABC))));
        }
        var row = new FileMetadata("abc", 1, 0, ABC);
        rejected(() -> BaselineChecks.validate(List.of(row, row)));
        rejected(() -> BaselineChecks.validate(List.of(new FileMetadata("abc", -1, 0, ABC))));
        rejected(() -> BaselineChecks.validate(List.of(new FileMetadata("abc", 1, 0, null))));
    }

    void authentication() throws IOException {
        String key = UUID.randomUUID().toString();
        byte[] data = {1, 2, 3};
        String tag = HexFormat.of().formatHex(BaselineChecks.sign(data, key));
        BaselineChecks.authenticate(data, key, tag);
        rejected(() -> BaselineChecks.sign(data, "  "));
        rejected(() -> BaselineChecks.sign(data, null));
        rejected(() -> BaselineChecks.authenticate(data, key, null));
        rejected(() -> BaselineChecks.authenticate(data, key + "x", tag));
        rejected(() -> BaselineChecks.authenticate(new byte[]{1, 2, 4}, key, tag));
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("filechecker-");
        try {
            var tests = new CoreScenarios();
            tests.changes(Files.createDirectory(dir.resolve("changes")));
            tests.filters(Files.createDirectory(dir.resolve("filters")));
            tests.large(Files.createDirectory(dir.resolve("large")));
            tests.link(Files.createDirectory(dir.resolve("links")));
            tests.errors(Files.createDirectory(dir.resolve("errors")));
            tests.validation();
            tests.authentication();
            System.out.println("7/7 OK");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
