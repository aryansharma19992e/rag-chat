package com.ragchat.common;

// Deliberately mirrors the shape the frontend already knows how to read
// (built for the earlier NestJS backend): { statusCode, message }, where
// message may be a single string or an array of validation messages.
public record ErrorResponse(int statusCode, Object message) {
}
