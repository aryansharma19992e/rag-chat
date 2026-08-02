package com.ragchat.usage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

// Illustrative USD-per-1M-token rates, current as of when this was written -
// check https://openai.com/api/pricing for the live numbers before using
// this for a real budget decision. The point of this service is to make
// per-document/per-question cost *visible*, not to be a billing system.
@Slf4j
@Service
public class UsageLogService {

    private record Pricing(double inputPerMillion, double outputPerMillion) {
    }

    private static final Map<String, Pricing> PRICING = Map.of(
            "text-embedding-3-small", new Pricing(0.02, 0),
            "gpt-4o-mini", new Pricing(0.15, 0.6)
    );

    public void logEmbedding(String documentId, String model, int tokenCount) {
        double cost = estimateCost(model, tokenCount, 0);
        log.info("[usage] embedding document={} model={} tokens={} est_cost_usd={}",
                documentId, model, tokenCount, String.format("%.6f", cost));
    }

    public void logChat(String context, String model, int promptTokens, int completionTokens) {
        double cost = estimateCost(model, promptTokens, completionTokens);
        log.info("[usage] chat context={} model={} prompt_tokens={} completion_tokens={} est_cost_usd={}",
                context, model, promptTokens, completionTokens, String.format("%.6f", cost));
    }

    private double estimateCost(String model, int inputTokens, int outputTokens) {
        Pricing pricing = PRICING.get(model);
        if (pricing == null) return 0;
        return (inputTokens / 1_000_000.0) * pricing.inputPerMillion()
                + (outputTokens / 1_000_000.0) * pricing.outputPerMillion();
    }
}
