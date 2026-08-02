package com.ragchat.document;

public enum DocumentSourceType {
    PDF("pdf"),
    URL("url");

    private final String value;

    DocumentSourceType(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}
