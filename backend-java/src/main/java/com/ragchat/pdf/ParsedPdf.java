package com.ragchat.pdf;

import java.util.List;

public record ParsedPdf(int pageCount, List<ParsedPage> pages) {
}
