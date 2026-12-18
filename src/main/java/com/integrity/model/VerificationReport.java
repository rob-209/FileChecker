package com.integrity.model;

import java.util.List;

public class VerificationReport {
    private final List<FileMetadata> modifiedFiles;
    private final List<FileMetadata> addedFiles;
    private final List<String> deletedFiles;

    public VerificationReport(List<FileMetadata> modifiedFiles, List<FileMetadata> addedFiles, List<String> deletedFiles) {
        this.modifiedFiles = modifiedFiles;
        this.addedFiles = addedFiles;
        this.deletedFiles = deletedFiles;
    }

    public boolean hasChanges() {
        return !modifiedFiles.isEmpty() || !addedFiles.isEmpty() || !deletedFiles.isEmpty();
    }

    public List<FileMetadata> getModifiedFiles() { return modifiedFiles; }
    public List<FileMetadata> getAddedFiles() { return addedFiles; }
    public List<String> getDeletedFiles() { return deletedFiles; }
}