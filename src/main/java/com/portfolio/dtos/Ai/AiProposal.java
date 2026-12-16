package com.portfolio.dtos.Ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One change the AI suggests. Never applied by the backend: the admin UI shows it as a
 * before/after card and only the user's "Apply" click saves it, through the normal endpoints.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiProposal {
    private String id;
    /** UPDATE_PROFILE, UPDATE_SEO, UPDATE_EXPERIENCE, UPDATE_PROJECT, NAVIGATE. */
    private String type;
    /** Record id for UPDATE_EXPERIENCE / UPDATE_PROJECT. */
    private Long targetId;
    /** Profile: title | aboutMe | availabilityNote. SEO: title | description | keywords. Others: description. */
    private String field;
    /** Short human label, e.g. "About me" or "Razorpay - description". */
    private String label;
    /** Value right now (filled in by the backend from the real data, not by the model). */
    private String currentValue;
    private String proposedValue;
    /** One sentence: why this change helps. */
    private String reason;
    /** For NAVIGATE: admin route to open. */
    private String route;
}
