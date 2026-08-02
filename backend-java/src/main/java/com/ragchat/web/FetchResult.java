package com.ragchat.web;

// Shared by UrlParsingService's two fetch strategies (plain HTTP GET via
// jsoup, and headless-browser rendering) so the caller doesn't need to know
// which one produced the text.
record FetchResult(String title, String text) {
}
