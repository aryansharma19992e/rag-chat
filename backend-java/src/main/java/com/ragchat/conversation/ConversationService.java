package com.ragchat.conversation;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// In-memory only, per the original brief: "in-memory per session ID is fine
// for now - don't over-engineer persistence yet." Sessions vanish on server
// restart, which is fine for a single-server dev/demo deployment; a real
// deployment would move this to Redis (already in the stack) without
// changing the public interface below.
@Slf4j
@Service
public class ConversationService {

    // Only recent turns are needed to disambiguate a follow-up question -
    // the rewrite prompt doesn't need the whole conversation, just enough to
    // resolve "it"/"that"/"page 5" references.
    private static final int MAX_TURNS = 6;
    private static final long SESSION_TTL_MILLIS = 60 * 60 * 1000L; // 1 hour idle

    private final Map<String, List<ConversationTurn>> sessions = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastAccessed = new ConcurrentHashMap<>();

    public synchronized List<ConversationTurn> getHistory(String sessionId) {
        lastAccessed.put(sessionId, Instant.now());
        return List.copyOf(sessions.getOrDefault(sessionId, List.of()));
    }

    public synchronized void appendTurn(String sessionId, ConversationTurn turn) {
        List<ConversationTurn> history = new ArrayList<>(sessions.getOrDefault(sessionId, List.of()));
        history.add(turn);
        while (history.size() > MAX_TURNS) {
            history.remove(0);
        }
        sessions.put(sessionId, history);
        lastAccessed.put(sessionId, Instant.now());
    }

    // Lazy sweep instead of a per-session timer - cheap, and good enough for
    // a dev-scale in-memory map that isn't expected to hold thousands of
    // concurrent sessions.
    @Scheduled(fixedRate = 15 * 60 * 1000L)
    public void evictStaleSessions() {
        Instant cutoff = Instant.now().minusMillis(SESSION_TTL_MILLIS);
        List<String> stale = lastAccessed.entrySet().stream()
                .filter(e -> e.getValue().isBefore(cutoff))
                .map(Map.Entry::getKey)
                .toList();
        for (String sessionId : stale) {
            sessions.remove(sessionId);
            lastAccessed.remove(sessionId);
        }
        if (!stale.isEmpty()) {
            log.info("Evicted {} stale conversation session(s)", stale.size());
        }
    }
}
