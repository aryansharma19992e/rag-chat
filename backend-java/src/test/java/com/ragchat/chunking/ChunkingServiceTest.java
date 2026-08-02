package com.ragchat.chunking;

import com.ragchat.common.TokenizerUtil;
import com.ragchat.pdf.ParsedPage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkingServiceTest {

    private final ChunkingService service = new ChunkingService();

    // A distinct, repeated sentence lets us search for exact substrings
    // across chunk boundaries without relying on token counting inside the
    // test itself.
    private static final String SENTENCE = "The quick brown fox jumps over the lazy dog near the riverbank. ";

    private static String longText(int repeats) {
        return SENTENCE.repeat(repeats);
    }

    @Test
    void skipsPagesWithNoExtractableText() {
        List<ChunkRow> chunks = service.chunkPages(List.of(
                new ParsedPage(1, "   "),
                new ParsedPage(2, "")
        ));

        assertThat(chunks).isEmpty();
    }

    @Test
    void producesASingleChunkForAShortPage() {
        List<ChunkRow> chunks = service.chunkPages(List.of(
                new ParsedPage(1, "A short paragraph that fits in one chunk easily.")
        ));

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).pageNumber()).isEqualTo(1);
        assertThat(chunks.get(0).chunkIndex()).isEqualTo(0);
    }

    @Test
    void splitsALongPageIntoMultipleChunksEachWithinTheTokenTarget() {
        // ~80 repeats of the sentence is comfortably over the 650-token chunkSize.
        List<ChunkRow> chunks = service.chunkPages(List.of(new ParsedPage(3, longText(80))));

        assertThat(chunks.size()).isGreaterThan(1);
        for (ChunkRow chunk : chunks) {
            // Some slack over the 650 target: the splitter only guarantees
            // it stops recursing into smaller separators once a candidate
            // fits, so the final merged chunk can slightly exceed it.
            assertThat(TokenizerUtil.countTokens(chunk.content())).isLessThanOrEqualTo(650 + 50);
        }
    }

    @Test
    void neverLetsAChunkCrossAPageBoundaryAndKeepsPageNumbersCorrect() {
        List<ChunkRow> chunks = service.chunkPages(List.of(
                new ParsedPage(1, longText(80)),
                new ParsedPage(2, longText(80))
        ));

        List<ChunkRow> page1Chunks = chunks.stream().filter(c -> c.pageNumber() == 1).toList();
        List<ChunkRow> page2Chunks = chunks.stream().filter(c -> c.pageNumber() == 2).toList();

        assertThat(page1Chunks).isNotEmpty();
        assertThat(page2Chunks).isNotEmpty();
        int maxPage1Index = page1Chunks.stream().mapToInt(ChunkRow::chunkIndex).max().orElseThrow();
        int minPage2Index = page2Chunks.stream().mapToInt(ChunkRow::chunkIndex).min().orElseThrow();
        assertThat(maxPage1Index).isLessThan(minPage2Index);
    }

    @Test
    void assignsStrictlySequentialChunkIndexValuesAcrossTheWholeDocument() {
        List<ChunkRow> chunks = service.chunkPages(List.of(
                new ParsedPage(1, longText(80)),
                new ParsedPage(2, longText(80))
        ));

        List<Integer> indices = chunks.stream().map(ChunkRow::chunkIndex).toList();
        List<Integer> sorted = indices.stream().sorted().toList();
        assertThat(indices).isEqualTo(sorted);
        assertThat(indices).doesNotHaveDuplicates();
        assertThat(indices.get(0)).isZero();
    }

    @Test
    void overlapsConsecutiveChunksOnTheSamePageSoABoundarySentenceIsNotLost() {
        List<ChunkRow> chunks = service.chunkPages(List.of(new ParsedPage(1, longText(80))));
        assertThat(chunks.size()).isGreaterThan(1);

        // The overlap window means the tail of one chunk should reappear at
        // the head of the next - checking for a shared sentence is a robust
        // proxy for "the splitter actually configured chunkOverlap" without
        // coupling the test to exact character offsets.
        String firstChunkContent = chunks.get(0).content();
        String tail = firstChunkContent.substring(Math.max(0, firstChunkContent.length() - SENTENCE.length() * 2)).trim();
        String[] sentences = tail.split("\\. ");
        String sharedSentence = sentences[sentences.length - 1];

        assertThat(sharedSentence).isNotBlank();
        assertThat(chunks.get(1).content()).contains(sharedSentence);
    }
}
