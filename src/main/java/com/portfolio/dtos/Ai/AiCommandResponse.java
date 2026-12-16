package com.portfolio.dtos.Ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What the command bar should do with a natural-language request. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiCommandResponse {
    /** NAVIGATE (open route) or ASK_COPILOT (hand the request to the copilot panel). */
    private String action;
    private String route;
    private String label;
}
