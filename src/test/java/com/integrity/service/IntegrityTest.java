package com.integrity.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;
import java.io.IOException;
import java.nio.file.*;

class IntegrityTest {
    @TempDir Path dir;
    private final CoreScenarios tests = new CoreScenarios();

    @Test void changes() throws IOException { tests.changes(dir); }
    @Test void filters() throws IOException { tests.filters(dir); }
    @Test void large() throws IOException { tests.large(dir); }
    @Test void errors() throws IOException { tests.errors(dir); }
    @Test void validation() throws IOException { tests.validation(); }
    @Test void authentication() throws IOException { tests.authentication(); }

    @Test void links() throws IOException {
        try {
            tests.link(dir);
        } catch (UnsupportedOperationException | FileSystemException ex) {
            Assumptions.assumeTrue(false, "Ссылки недоступны — " + ex.getMessage());
        }
    }
}
