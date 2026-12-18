
package com.integrity.service;

import java.io.IOException;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

public class FolderWatchService {

    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread watchThread;
    private WatchService watchService;

    // Связывает каждый WatchKey с папкой, которую он отслеживает
    private final Map<WatchKey, Path> watchedDirectories = new HashMap<>();

    public void startWatching(
            Path rootDir,
            Set<String> excludedExtensions,
            Consumer<String> onEvent
    ) {
        if (running.get()) {
            return;
        }

        running.set(true);

        watchThread = new Thread(() -> {
            try (WatchService ws = FileSystems.getDefault().newWatchService()) {

                this.watchService = ws;

                Path absoluteRoot = rootDir.toAbsolutePath().normalize();

                if (!Files.isDirectory(absoluteRoot)) {
                    throw new IOException("Выбранная директория не существует: " + absoluteRoot);
                }

                // Регистрируем корневую папку и все вложенные папки
                registerDirectoryTree(absoluteRoot, ws);

                onEvent.accept("[WATCH: INFO] Зарегистрированы все вложенные директории");

                while (running.get()) {

                    WatchKey key = ws.take();

                    Path currentDirectory = watchedDirectories.get(key);

                    if (currentDirectory == null) {
                        key.reset();
                        continue;
                    }

                    for (WatchEvent<?> event : key.pollEvents()) {

                        WatchEvent.Kind<?> kind = event.kind();

                        if (kind == StandardWatchEventKinds.OVERFLOW) {
                            onEvent.accept("[WATCH: WARNING] Переполнение очереди событий");
                            continue;
                        }

                        Path changedName = (Path) event.context();
                        Path changedPath = currentDirectory.resolve(changedName).normalize();

                        boolean isDirectory = Files.isDirectory(changedPath);

                        // Если появилась новая папка, начинаем
                        // отслеживать и её содержимое, включая следующие уровни
                        if (kind == StandardWatchEventKinds.ENTRY_CREATE && isDirectory) {
                            registerDirectoryTree(changedPath, ws);
                        }

                        // Исключения по расширениям применяем только к файлам
                        if (!isDirectory && isExcluded(changedPath.getFileName().toString(), excludedExtensions)) {
                            continue;
                        }

                        String tag;

                        if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                            tag = "[WATCH: ADDED] ";
                        } else if (kind == StandardWatchEventKinds.ENTRY_MODIFY) {
                            tag = "[WATCH: MODIFIED] ";
                        } else if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
                            tag = "[WATCH: DELETED] ";
                        } else {
                            continue;
                        }

                        onEvent.accept(tag + changedPath);
                    }

                    boolean valid = key.reset();

                    if (!valid) {
                        watchedDirectories.remove(key);
                    }
                }

            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();

            } catch (ClosedWatchServiceException ignored) {
                // Штатная остановка наблюдателя

            } catch (IOException e) {
                onEvent.accept("[WATCH: ERROR] " + e.getMessage());

            } finally {
                watchedDirectories.clear();
                watchService = null;
                running.set(false);
            }

        }, "integrity-folder-watcher");

        watchThread.setDaemon(true);
        watchThread.start();
    }

    // Рекурсивная регистрация всех существующих папок
    private void registerDirectoryTree(Path rootDir, WatchService ws) throws IOException {

        try (Stream<Path> paths = Files.walk(rootDir)) {

            paths.filter(Files::isDirectory)
                    .forEach(directory -> {
                        try {
                            WatchKey key = directory.register(
                                    ws,
                                    StandardWatchEventKinds.ENTRY_CREATE,
                                    StandardWatchEventKinds.ENTRY_MODIFY,
                                    StandardWatchEventKinds.ENTRY_DELETE
                            );

                            watchedDirectories.put(key, directory);

                        } catch (IOException e) {
                            throw new RuntimeException(
                                    "Не удалось зарегистрировать папку: " + directory,
                                    e
                            );
                        }
                    });
        } catch (RuntimeException e) {
            if (e.getCause() instanceof IOException ioException) {
                throw ioException;
            }
            throw e;
        }
    }

    public void stopWatching() {

        running.set(false);

        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {
            }
        }

        if (watchThread != null) {
            watchThread.interrupt();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    private boolean isExcluded(String fileName, Set<String> excludedExtensions) {

        if (excludedExtensions == null || excludedExtensions.isEmpty()) {
            return false;
        }

        String lower = fileName.toLowerCase();

        for (String ext : excludedExtensions) {

            if (ext == null) {
                continue;
            }

            String normalized = ext.trim().toLowerCase();

            if (!normalized.isEmpty() && lower.endsWith(normalized)) {
                return true;
            }
        }

        return false;
    }
}
