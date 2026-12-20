package com.observability.ingest;

import java.util.Set;

/** Canonicalize only supported v1 wire aliases, before validation, deduplication and projection. */
public final class BusinessEventNames {
    private BusinessEventNames() {}

    private static final Set<String> V1 = Set.of(
            "mbank_card_click",
            "mbank_human_click",
            "mbank_page_view",
            "mbank_session_start",
            "mbank_online_heartbeat",
            "mbank_question_submit",
            "mbank_turn_client_timing",
            "mbank_answer_presented",
            "mbank_suggestion_impression",
            "mbank_suggestion_click",
            "mbank_turn_outcome",
            "mbank_result_card_impression",
            "mbank_result_card_click",
            "mbank_business_flow_started",
            "mbank_business_flow_completed",
            "mbank_session_complete",
            "mbank_session_interrupted");

    public static String canonical(String name) {
        if (name == null || !name.startsWith("app_")) return name;
        String legacy = "mbank_" + name.substring(4);
        return V1.contains(legacy) ? legacy : name;
    }
}
