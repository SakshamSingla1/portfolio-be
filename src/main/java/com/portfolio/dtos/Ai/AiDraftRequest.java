package com.portfolio.dtos.Ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/** "Write with AI" from a form field. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AiDraftRequest {
    /** BIO, HEADLINE, EXPERIENCE_DESCRIPTION, PROJECT_DESCRIPTION, BLOG_POST, ... (unknown -> GENERIC). */
    @NotBlank
    private String contentType;
    /** What to do: "write", "improve", "shorten", "expand", "fix grammar", or free text. */
    @Size(max = 500)
    private String instruction;
    /** Whatever is in the field right now (may be HTML, may be empty). */
    @Size(max = 20000)
    private String currentText;
    /** Other values already typed in the form (company, job title, project name, ...). */
    private Map<String, String> context;
}
