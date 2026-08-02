package com.ragchat.document;

public enum DocumentStatus {
    PROCESSING("processing"),
    READY("ready"),
    FAILED("failed");

    private final String value;

    DocumentStatus(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
