package com.integrity.ui;

import com.integrity.model.FileMetadata;
import com.integrity.model.VerificationReport;
import com.integrity.service.BaselineService;
import com.integrity.service.FolderWatchService;
import com.integrity.service.HashService;
import com.integrity.service.IntegrityService;
import javafx.application.Platform;
import javafx.scene.layout.HBox;
import com.integrity.service.Extensions;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class MainController {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss");

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "file-checker");
        thread.setDaemon(true);
        return thread;
    });
    private Task<?> active;
    private boolean closed;
    private static final int LOG_LIMIT = 5000;
    private final List<String> pending = new ArrayList<>();
    private boolean scheduled;
    @FXML private HBox actions;
    @FXML private Button watchButton;
    @FXML private TextField excludeField;
    @FXML private PasswordField hmacKeyField;
    @FXML private ListView<String> reportListView;
    @FXML private ProgressBar progressBar;
    @FXML private Label statusLabel;

    private final ObservableList<String> logItems = FXCollections.observableArrayList();

    private final HashService hashService = new HashService();
    private final BaselineService baselineService = new BaselineService();
    private final IntegrityService integrityService = new IntegrityService(hashService);
    private final FolderWatchService folderWatchService = new FolderWatchService();

    private Path watchedDirectory;

    @FXML
    public void initialize() {
        reportListView.setItems(logItems);
        reportListView.setCellFactory(listView -> new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                    return;
                }
                setText(item);
                if (item.contains("[ADDED]") || item.contains("[WATCH: ADDED]")) {
                    setStyle("-fx-text-fill: #1b6e28; -fx-background-color: #eaf7ed; -fx-font-weight: bold;");
                } else if (item.contains("[MODIFIED]") || item.contains("[WATCH: MODIFIED]")) {
                    setStyle("-fx-text-fill: #8a5300; -fx-background-color: #fff6e0; -fx-font-weight: bold;");
                } else if (item.contains("[DELETED]") || item.contains("[WATCH: DELETED]")) {
                    setStyle("-fx-text-fill: #9e1b1b; -fx-background-color: #fdeaea; -fx-font-weight: bold;");
                } else if (item.contains("[WATCH:")) {
                    setStyle("-fx-text-fill: #0b4f6c; -fx-background-color: #e6f4f8;");
                } else if (item.contains("НАРУШЕНИЯ ЦЕЛОСТНОСТИ")) {
                    setStyle("-fx-text-fill: #9e1b1b; -fx-font-weight: bold;");
                } else if (item.contains("ЦЕЛОСТНОСТЬ ПОДТВЕРЖДЕНА")) {
                    setStyle("-fx-text-fill: #1b6e28; -fx-font-weight: bold;");
                } else {
                    setStyle("");
                }
            }
        });
    }

    public void shutdown() {
        closed = true;
        if (active != null) active.cancel(true);
        worker.shutdownNow();
        hmacKeyField.clear();
        folderWatchService.stopWatching();
    }

    @FXML
    private void handleCreateBaseline() {
        if (hmacKeyField.getText().isBlank()) {
            statusLabel.setText("Введите ключ HMAC");
            hmacKeyField.requestFocus();
            return;
        }
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Выберите директорию для создания эталона");
        File selectedDirectory = directoryChooser.showDialog(reportListView.getScene().getWindow());

        if (selectedDirectory != null) {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Сохранить эталонный набор (JSON)");
            fileChooser.setInitialFileName("baseline.json");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON файлы (*.json)", "*.json"));
            File saveFile = fileChooser.showSaveDialog(reportListView.getScene().getWindow());

            if (saveFile != null) {
                runAsyncBaselineCreation(
                        selectedDirectory.toPath(),
                        saveFile.toPath(),
                        parseExcludedExtensions(),
                        getSecretKey()
                );
            }
        }
    }

    @FXML
    private void handleVerify() {
        if (hmacKeyField.getText().isBlank()) {
            statusLabel.setText("Введите ключ HMAC");
            hmacKeyField.requestFocus();
            return;
        }
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Выберите проверяемую директорию");
        File selectedDirectory = directoryChooser.showDialog(reportListView.getScene().getWindow());

        if (selectedDirectory != null) {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Выберите файл эталона (JSON)");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON файлы (*.json)", "*.json"));
            File baselineFile = fileChooser.showOpenDialog(reportListView.getScene().getWindow());

            if (baselineFile != null) {
                runAsyncVerification(
                        selectedDirectory.toPath(),
                        baselineFile.toPath(),
                        parseExcludedExtensions(),
                        getSecretKey()
                );
            }
        }
    }

    @FXML
    private void handleToggleWatch() {
        if (folderWatchService.isRunning()) {
            folderWatchService.stopWatching();
            watchButton.setText("Автомониторинг: ВЫКЛ");
            statusLabel.setText("Автомониторинг остановлен");
            appendLine("[" + now() + "] [WATCH: INFO] Мониторинг директории остановлен: " + watchedDirectory);
            return;
        }

        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Выберите директорию для мониторинга в реальном времени");
        File selectedDirectory = directoryChooser.showDialog(reportListView.getScene().getWindow());

        if (selectedDirectory != null) {
            watchedDirectory = selectedDirectory.toPath();
            Set<String> excluded = parseExcludedExtensions();
            folderWatchService.startWatching(watchedDirectory, excluded, eventText ->
                    Platform.runLater(() -> {
                        if (closed) return;
                        appendLine("[" + now() + "] " + eventText);
                        if (!folderWatchService.isRunning()) {
                            watchButton.setText("Автомониторинг: ВЫКЛ");
                            if (active == null) statusLabel.setText("Мониторинг остановлен");
                        }
                    })
            );
            watchButton.setText("Автомониторинг: ВКЛ");
            statusLabel.setText("Мониторинг активен: " + watchedDirectory.getFileName());
            appendLine("[" + now() + "] [WATCH: INFO] Запущен мониторинг директории: " + watchedDirectory);
        }
    }

    @FXML
    private void handleSaveReport() {
        flushLog();
        if (logItems.isEmpty()) {
            statusLabel.setText("Нет данных для сохранения");
            return;
        }

        FileChooser fileChooser = new FileChooser();
        fileChooser.setTitle("Сохранить отчёт о проверке");
        fileChooser.setInitialFileName("integrity-report.txt");
        fileChooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Текстовый файл (*.txt)", "*.txt"),
                new FileChooser.ExtensionFilter("HTML-отчёт (*.html)", "*.html")
        );

        File targetFile = fileChooser.showSaveDialog(reportListView.getScene().getWindow());
        if (targetFile == null) {
            return;
        }

        try {
            String content = targetFile.getName().toLowerCase().endsWith(".html")
                    ? buildHtmlReport()
                    : String.join(System.lineSeparator(), logItems) + System.lineSeparator();
            Files.writeString(targetFile.toPath(), content, StandardCharsets.UTF_8);
            statusLabel.setText("Отчёт сохранён: " + targetFile.getName());
            appendLine("[" + now() + "] Отчёт экспортирован в файл: " + targetFile.toPath());
        } catch (IOException e) {
            statusLabel.setText("Ошибка при сохранении отчёта");
            appendLine("[ОШИБКА] Не удалось сохранить отчёт: " + e.getMessage());
        }
    }

    @FXML
    private void handleClearLog() {
        pending.clear();
        logItems.clear();
        statusLabel.setText("Журнал очищен");
    }

    private void runAsyncBaselineCreation(Path rootDir, Path destFile, Set<String> excludedExtensions, String secretKey) {
        setBusy(true, "Сканирование каталога и расчёт SHA-256...");

        Task<Integer> task = new Task<>() {
            @Override
            protected Integer call() throws Exception {
                if (destFile.toAbsolutePath().getParent().toRealPath().startsWith(rootDir.toRealPath()))
                    throw new IOException("Сохраните эталон вне проверяемого каталога");
                List<FileMetadata> baseline = integrityService.generateBaseline(rootDir, excludedExtensions,
                        (done, total) -> updateProgress(done, total));
                baselineService.saveBaseline(baseline, destFile, secretKey);
                return baseline.size();
            }
        };

        task.setOnSucceeded(e -> {
            setBusy(false, "Эталон успешно сформирован");
            String time = now();
            appendLine("==================================================");
            appendLine("[" + time + "] СОЗДАНИЕ ЭТАЛОНА ЗАВЕРШЕНО");
            appendLine("Директория: " + rootDir);
            appendLine("Файл эталона: " + destFile);
            appendLine("Исключения: " + (excludedExtensions.isEmpty() ? "нет" : String.join(", ", excludedExtensions)));
            appendLine("Подпись: HMAC-SHA256 применена");
            appendLine("Обработано файлов: " + task.getValue());
            appendLine("==================================================");
        });

        task.setOnFailed(e -> {
            setBusy(false, "Ошибка при создании эталона");
            appendLine("[ОШИБКА] Не удалось создать эталон: " + task.getException().getMessage());
        });

        submit(task);
    }

    private void runAsyncVerification(Path rootDir, Path baselineFile, Set<String> excludedExtensions, String secretKey) {
        appendLine("[" + now() + "] Начата проверка " + rootDir);
        setBusy(true, "Проверка целостности файлов...");

        Task<VerificationReport> task = new Task<>() {
            @Override
            protected VerificationReport call() throws Exception {
                List<FileMetadata> loaded = baselineService.loadBaselineWithVerification(baselineFile, secretKey);
                return integrityService.verify(rootDir, loaded, excludedExtensions,
                        (done, total) -> updateProgress(done, total));
            }
        };

        task.setOnSucceeded(e -> {
            setBusy(false, "Проверка завершена");
            printReport(rootDir, baselineFile, task.getValue());
        });

        task.setOnFailed(e -> {
            setBusy(false, "Ошибка при проверке");
            appendLine("[ОШИБКА] Не удалось выполнить проверку: " + task.getException().getMessage());
        });

        submit(task);
    }

    private void submit(Task<?> task) {
        active = task;
        progressBar.progressProperty().bind(task.progressProperty());
        worker.execute(task);
    }

    private void printReport(Path rootDir, Path baselineFile, VerificationReport report) {
        String time = now();

        appendLine("==================================================");
        appendLine("[" + time + "] ОТЧЁТ О ПРОВЕРКЕ ЦЕЛОСТНОСТИ");
        appendLine("Проверяемая директория: " + rootDir);
        appendLine("Эталонный набор: " + baselineFile);

        appendLine("[HMAC-SHA256] Подлинность эталона подтверждена.");
        appendLine("Исключения расширений — " + parseExcludedExtensions());
        appendLine("--------------------------------------------------");

        if (!report.hasChanges()) {
            appendLine("СТАТУС: ЦЕЛОСТНОСТЬ ПОДТВЕРЖДЕНА (в пределах выбранного фильтра).");
        } else {
            appendLine("СТАТУС: ОБНАРУЖЕНЫ НАРУШЕНИЯ ЦЕЛОСТНОСТИ!");

            appendLine("Всего изменено " + report.getModifiedFiles().size() + ", добавлено "
                    + report.getAddedFiles().size() + ", удалено " + report.getDeletedFiles().size());
            appendLine("1. Изменённые файлы (" + report.getModifiedFiles().size() + "):");
            if (report.getModifiedFiles().isEmpty()) {
                appendLine("   — отсутствуют");
            } else {
                for (FileMetadata file : report.getModifiedFiles()) {
                    appendLine("   [MODIFIED] " + file.getRelativePath() + " (новый SHA-256: " + file.getSha256Hash() + ")");
                }
            }

            appendLine("2. Добавленные файлы (" + report.getAddedFiles().size() + "):");
            if (report.getAddedFiles().isEmpty()) {
                appendLine("   — отсутствуют");
            } else {
                for (FileMetadata file : report.getAddedFiles()) {
                    appendLine("   [ADDED] " + file.getRelativePath() + " (SHA-256: " + file.getSha256Hash() + ")");
                }
            }

            appendLine("3. Удалённые файлы (" + report.getDeletedFiles().size() + "):");
            if (report.getDeletedFiles().isEmpty()) {
                appendLine("   — отсутствуют");
            } else {
                for (String deletedPath : report.getDeletedFiles()) {
                    appendLine("   [DELETED] " + deletedPath);
                }
            }
        }
        appendLine("==================================================");
    }

    private String buildHtmlReport() {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"UTF-8\">")
                .append("<title>Отчёт о контроле целостности</title>")
                .append("<style>body{font-family:Consolas,monospace;background:#f8f9fa;padding:20px;}")
                .append(".line{padding:3px 8px;margin:1px 0;white-space:pre-wrap;}")
                .append(".added{background:#eaf7ed;color:#1b6e28;font-weight:bold;}")
                .append(".mod{background:#fff6e0;color:#8a5300;font-weight:bold;}")
                .append(".del{background:#fdeaea;color:#9e1b1b;font-weight:bold;}")
                .append(".watch{background:#e6f4f8;color:#0b4f6c;}</style></head><body>")
                .append("<h2>Отчёт о проверке целостности файлов</h2>");

        for (String line : logItems) {
            String escaped = escapeHtml(line);
            String cssClass = "line";
            if (line.contains("[ADDED]") || line.contains("[WATCH: ADDED]")) {
                cssClass += " added";
            } else if (line.contains("[MODIFIED]") || line.contains("[WATCH: MODIFIED]")) {
                cssClass += " mod";
            } else if (line.contains("[DELETED]") || line.contains("[WATCH: DELETED]")) {
                cssClass += " del";
            } else if (line.contains("[WATCH:")) {
                cssClass += " watch";
            }
            html.append("<div class=\"").append(cssClass).append("\">").append(escaped).append("</div>");
        }

        html.append("</body></html>");
        return html.toString();
    }

    private String escapeHtml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    private String getSecretKey() {
        return hmacKeyField != null ? hmacKeyField.getText() : "";
    }

    private Set<String> parseExcludedExtensions() {
        return Extensions.normalize(Arrays.asList(excludeField.getText().split("[,;\\s]+")));
    }

    private void appendLine(String line) {
        if (closed) return;
        if (pending.size() > LOG_LIMIT) return;
        pending.add(line.replace('\n', ' ').replace('\r', ' '));
        if (!scheduled) {
            scheduled = true;
            Platform.runLater(this::flushLog);
        }
    }

    private void flushLog() {
        scheduled = false;
        if (closed || pending.isEmpty()) return;
        int room = LOG_LIMIT - logItems.size();
        if (pending.size() > room) {
            if (pending.size() >= LOG_LIMIT) {
                logItems.clear();
                pending.subList(LOG_LIMIT - 1, pending.size()).clear();
                pending.add("[Журнал сокращён до 5000 строк]");
            } else {
                logItems.remove(0, pending.size() - room);
            }
        }
        logItems.addAll(pending);
        pending.clear();
        reportListView.scrollTo(logItems.size() - 1);
    }

    private void setBusy(boolean busy, String statusText) {
        if (closed) return;
        actions.setDisable(busy);
        excludeField.setDisable(busy);
        hmacKeyField.setDisable(busy);
        if (!busy) {
            progressBar.progressProperty().unbind();
            active = null;
        }
        statusLabel.setText(statusText);
        progressBar.setVisible(busy);
        progressBar.setProgress(busy ? ProgressBar.INDETERMINATE_PROGRESS : 0.0);
    }

    private String now() {
        return LocalDateTime.now().format(TIME_FORMATTER);
    }
}