package com.ragchat.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

// Simple in-memory sliding-window limiter, keyed by (route pattern, client
// IP). Good enough for a single-instance dev/demo deployment; a multi-node
// deployment would move the counters to Redis (already in the stack)
// without changing the rule table below.
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private record Rule(Pattern path, String method, int limit, long windowMillis) {
    }

    private final List<Rule> rules = List.of(
            // Parsing+embedding is the most expensive path - keep it tight.
            new Rule(Pattern.compile("^/documents/upload$"), "POST", 5, 60_000),
            new Rule(Pattern.compile("^/collections/[^/]+/upload$"), "POST", 5, 60_000),
            new Rule(Pattern.compile("^/documents/[^/]+/(ask|chat)$"), "POST", 20, 60_000),
            new Rule(Pattern.compile("^/collections/[^/]+/(ask|chat)$"), "POST", 20, 60_000)
    );

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();
        String method = request.getMethod();

        for (Rule rule : rules) {
            if (!rule.method().equals(method) || !rule.path().matcher(path).matches()) {
                continue;
            }

            String key = rule.path().pattern() + ":" + request.getRemoteAddr();
            Deque<Long> timestamps = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
            long now = System.currentTimeMillis();

            synchronized (timestamps) {
                while (!timestamps.isEmpty() && now - timestamps.peekFirst() > rule.windowMillis()) {
                    timestamps.pollFirst();
                }
                if (timestamps.size() >= rule.limit()) {
                    response.setStatus(429);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"statusCode\":429,\"message\":\"Too many requests\"}");
                    return false;
                }
                timestamps.addLast(now);
            }
            break;
        }
        return true;
    }
}
