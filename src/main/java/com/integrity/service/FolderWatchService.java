package com.integrity.service;

import java.io.IOException;
import java.nio.file.*;
import java.util.Set;
import java.util.function.Consumer;

public class FolderWatchService {

    private volatile Thread watchThread;

    public synchronized void startWatching(Path rootDir, Set<String> excludedExtensions, Consumer<String> onEvent) {
        if (isRunning()) return;
        Set<String> filters = Extensions.normalize(excludedExtensions);

        watchThread = new Thread(() -> {
            try (WatchService ws = FileSystems.getDefault().newWatchService()) {
                if (Files.isSymbolicLink(rootDir)) throw new IOException("Ссылка вместо каталога");
                rootDir.register(
                        ws,
                        StandardWatchEventKinds.ENTRY_CREATE,
                        StandardWatchEventKinds.ENTRY_MODIFY,
                        StandardWatchEventKinds.ENTRY_DELETE
                );

                while (Thread.currentThread() == watchThread) {
                    WatchKey key = ws.take();
                    for (WatchEvent<?> event : key.pollEvents()) {
                        if (Thread.currentThread() != watchThread) return;
                        WatchEvent.Kind<?> kind = event.kind();
                        if (kind == StandardWatchEventKinds.OVERFLOW) {
                            onEvent.accept("[WATCH: ERROR] Потеря событий. Выполните полную проверку.");
                            continue;
                        }

                        Path changedName = (Path) event.context();
                        String fileName = changedName.toString();

                        if (Extensions.excluded(fileName, filters)) {
                            continue;
                        }

                        String tag;
                        if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                            tag = "[WATCH: ADDED] ";
                        } else if (kind == StandardWatchEventKinds.ENTRY_MODIFY) {
                            tag = "[WATCH: MODIFIED] ";
                        } else {
                            tag = "[WATCH: DELETED] ";
                        }

                        onEvent.accept(tag + rootDir.resolve(changedName));
                    }

                    boolean valid = key.reset();
                    if (!valid) {
                        break;
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (ClosedWatchServiceException ignored) {
                // Штатная остановка наблюдателя
            } catch (IOException e) {
                onEvent.accept("[WATCH: ERROR] " + e.getMessage());
            } finally {
                synchronized (this) {
                    if (watchThread == Thread.currentThread()) {
                        watchThread = null;
                        onEvent.accept("[WATCH: STOP] Мониторинг завершён");
                    }
                }
            }
        }, "integrity-folder-watcher");
        watchThread.setDaemon(true);
        watchThread.start();
    }

    public synchronized void stopWatching() {
        Thread previous = watchThread;
        watchThread = null;
        if (previous != null) previous.interrupt();
    }

    public boolean isRunning() {
        return watchThread != null;
    }
}
