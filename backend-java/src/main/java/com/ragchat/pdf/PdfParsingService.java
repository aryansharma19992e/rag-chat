package com.ragchat.pdf;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.reader.pdf.config.PdfDocumentReaderConfig;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class PdfParsingService {

    // Pages with fewer extractable characters than this are almost certainly
    // scanned images with no text layer underneath. We keep the page (it
    // still counts toward pageCount) but log it and produce no chunks for
    // it, rather than failing the whole document over one bad page.
    private static final int MIN_EXTRACTABLE_CHARS = 20;

    public ParsedPdf parse(byte[] fileBytes) {
        // pagesPerDocument(1) makes the reader emit exactly one Document per
        // PDF page, with the page number carried as metadata - this is what
        // lets every downstream chunk keep a single, unambiguous page number
        // for citations.
        PdfDocumentReaderConfig config = PdfDocumentReaderConfig.builder()
                .withPagesPerDocument(1)
                .build();

        PagePdfDocumentReader reader = new PagePdfDocumentReader(new ByteArrayResource(fileBytes), config);
        List<Document> pageDocuments = reader.get();

        List<ParsedPage> pages = new ArrayList<>();
        for (Document doc : pageDocuments) {
            Object startPage = doc.getMetadata().get(PagePdfDocumentReader.METADATA_START_PAGE_NUMBER);
            // Spring AI's METADATA_START_PAGE_NUMBER is already 1-indexed -
            // verified empirically after an off-by-one bug: adding +1 here
            // shifted a known 22-page PDF's stored page numbers to 2-23.
            int pageNumber = startPage instanceof Number n ? n.intValue() : 0;
            String text = doc.getText() != null ? doc.getText() : "";
            pages.add(new ParsedPage(pageNumber, text));
        }

        for (ParsedPage page : pages) {
            if (page.text().trim().length() < MIN_EXTRACTABLE_CHARS) {
                log.warn("Page {} has near-zero extractable text ({} chars) - likely a scanned/image page. " +
                        "Continuing without it.", page.pageNumber(), page.text().trim().length());
            }
        }

        return new ParsedPdf(pages.size(), pages);
    }
}
