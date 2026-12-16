package com.portfolio.dtos.Ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiInsightsResponse {
    private String headline;
    private String summary;
    private List<String> wins;
    private List<Suggestion> suggestions;
    private String generatedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Suggestion {
        private String title;
        private String detail;
        /** HIGH, MEDIUM or LOW. */
        private String impact;
        /** Admin route where the user can act on it. */
        private String route;
    }
}
