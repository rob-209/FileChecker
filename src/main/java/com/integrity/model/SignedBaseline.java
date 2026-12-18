package com.integrity.model;

import java.util.ArrayList;
import java.util.List;

public class SignedBaseline {
    private List<FileMetadata> entries = new ArrayList<>();
    private String hmacSha256;

    public SignedBaseline() {
    }

    public SignedBaseline(List<FileMetadata> entries, String hmacSha256) {
        this.entries = entries;
        this.hmacSha256 = hmacSha256;
    }

    public List<FileMetadata> getEntries() {
        return entries;
    }

    public void setEntries(List<FileMetadata> entries) {
        this.entries = entries;
    }

    public String getHmacSha256() {
        return hmacSha256;
    }

    public void setHmacSha256(String hmacSha256) {
        this.hmacSha256 = hmacSha256;
    }
}