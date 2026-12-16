package com.portfolio.dtos.Ai;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiDraftResponse {
    /** Simple HTML (p, ul/li, strong, em) ready for the rich text editor. */
    private String text;
}
