package com.ragchat.chunking;

import com.ragchat.common.TokenizerUtil;
import com.ragchat.pdf.ParsedPage;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

// A Java port of LangChain's RecursiveCharacterTextSplitter algorithm (the
// Node backend's chunking.service.ts), so both implementations produce
// equivalent chunk boundaries from the same input text.
@Service
public class ChunkingService {

    // 650 sits in the middle of the requested 500-800 token target. 100
    // tokens of overlap means a fact sentence sitting on a chunk boundary
    // still shows up whole in at least one of the two neighboring chunks.
    // Counted via TokenizerUtil (cl100k_base) so "650 tokens" means the same
    // thing here as it does to the OpenAI API - not a character-count guess.
    private static final int CHUNK_SIZE = 650;
    private static final int CHUNK_OVERLAP = 100;

    // Try paragraph, then line, then sentence, then word boundaries before
    // ever falling back to an arbitrary character cut ("").
    private static final List<String> SEPARATORS = List.of("\n\n", "\n", ". ", " ", "");

    // Chunked per-page (never across a page boundary) so that every chunk
    // can carry a single, unambiguous page number for citations - splitting
    // the whole document as one blob would let a chunk straddle two pages.
    public List<ChunkRow> chunkPages(List<ParsedPage> pages) {
        List<ChunkRow> chunks = new ArrayList<>();
        int chunkIndex = 0;

        for (ParsedPage page : pages) {
            if (page.text().isBlank()) {
                continue;
            }
            for (String content : splitText(page.text(), SEPARATORS)) {
                chunks.add(new ChunkRow(page.pageNumber(), chunkIndex++, content));
            }
        }

        return chunks;
    }

    private List<String> splitText(String text, List<String> separators) {
        String separator = separators.get(separators.size() - 1);
        List<String> remainingSeparators = List.of();

        for (int i = 0; i < separators.size(); i++) {
            String candidate = separators.get(i);
            if (candidate.isEmpty() || text.contains(candidate)) {
                separator = candidate;
                remainingSeparators = separators.subList(i + 1, separators.size());
                break;
            }
        }

        List<String> pieces = splitBySeparator(text, separator);

        List<String> finalChunks = new ArrayList<>();
        List<String> goodPieces = new ArrayList<>();

        for (String piece : pieces) {
            if (TokenizerUtil.countTokens(piece) <= CHUNK_SIZE) {
                goodPieces.add(piece);
                continue;
            }
            if (!goodPieces.isEmpty()) {
                finalChunks.addAll(mergePieces(goodPieces, separator));
                goodPieces.clear();
            }
            // This single piece is still too big even at this separator
            // level - recurse into finer-grained separators.
            finalChunks.addAll(remainingSeparators.isEmpty() ? List.of(piece) : splitText(piece, remainingSeparators));
        }
        if (!goodPieces.isEmpty()) {
            finalChunks.addAll(mergePieces(goodPieces, separator));
        }

        return finalChunks;
    }

    private List<String> splitBySeparator(String text, String separator) {
        if (separator.isEmpty()) {
            List<String> chars = new ArrayList<>(text.length());
            for (int i = 0; i < text.length(); i++) {
                chars.add(String.valueOf(text.charAt(i)));
            }
            return chars;
        }
        return List.of(text.split(Pattern.quote(separator), -1));
    }

    // Greedily packs pieces into chunks up to CHUNK_SIZE tokens, then starts
    // the next chunk with a trailing overlap window (up to CHUNK_OVERLAP
    // tokens) from the end of the previous one.
    private List<String> mergePieces(List<String> pieces, String separator) {
        int separatorTokens = TokenizerUtil.countTokens(separator);
        List<String> chunks = new ArrayList<>();
        List<String> window = new ArrayList<>();
        int windowTokens = 0;

        for (String piece : pieces) {
            int pieceTokens = TokenizerUtil.countTokens(piece);
            int joinTokens = window.isEmpty() ? 0 : separatorTokens;

            if (windowTokens + joinTokens + pieceTokens > CHUNK_SIZE && !window.isEmpty()) {
                chunks.add(String.join(separator, window));

                List<String> overlap = new ArrayList<>();
                int overlapTokens = 0;
                for (int i = window.size() - 1; i >= 0; i--) {
                    int t = TokenizerUtil.countTokens(window.get(i));
                    if (overlapTokens + t > CHUNK_OVERLAP) {
                        break;
                    }
                    overlap.add(0, window.get(i));
                    overlapTokens += t;
                }
                window = overlap;
                windowTokens = overlapTokens;
            }

            window.add(piece);
            windowTokens += pieceTokens + (window.size() > 1 ? separatorTokens : 0);
        }

        if (!window.isEmpty()) {
            chunks.add(String.join(separator, window));
        }
        return chunks;
    }
}
