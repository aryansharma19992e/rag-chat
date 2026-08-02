package com.ragchat.chat;

import java.util.List;

public record ChatResult(String answer, List<Citation> citations, List<String> followUpQuestions, String standaloneQuestion) {
    public static ChatResult from(AskResult result, String standaloneQuestion) {
        return new ChatResult(result.answer(), result.citations(), result.followUpQuestions(), standaloneQuestion);
    }
}
