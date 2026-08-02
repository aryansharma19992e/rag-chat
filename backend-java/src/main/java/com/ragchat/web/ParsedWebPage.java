package com.ragchat.web;

import com.ragchat.pdf.ParsedPage;

import java.util.List;

// A fetched URL is treated as a single "page" (page number 1) so it can flow
// through the same ChunkingService/ParsedPage machinery PDFs use - the only
// difference is where the text came from.
public record ParsedWebPage(String title, List<ParsedPage> pages) {
}
