package com.ragchat.chat;

import java.util.List;

public record AskResult(String answer, List<Citation> citations, List<String> followUpQuestions) {
}
