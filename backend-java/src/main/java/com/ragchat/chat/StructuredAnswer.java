package com.ragchat.chat;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

// Structured output schema for the main answer call. Using a schema (rather
// than asking for JSON in plain prose and hoping the model complies) means
// OpenAI enforces the shape server-side - Spring AI's BeanOutputConverter
// builds a JSON schema from this record, and the @JsonPropertyDescription
// annotations double as instructions the model actually sees as part of
// that schema.
public record StructuredAnswer(
        @JsonPropertyDescription("The answer to the question, grounded strictly in the provided excerpts. If the excerpts do not contain enough information to answer, this must be exactly: \"I couldn't find this in the document.\"")
        String answer,

        @JsonPropertyDescription("Up to 3 natural follow-up questions a reader might ask next, based on this answer and the surrounding document content. Must be an empty array if the answer was the not-found message.")
        List<String> followUpQuestions
) {
}
