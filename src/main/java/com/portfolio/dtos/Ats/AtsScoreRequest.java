package com.portfolio.dtos.Ats;

import jakarta.validation.constraints.Size;

/** Optional job description to match the resume against. */
public record AtsScoreRequest(@Size(max = 20000, message = "Job description is too long (20,000 characters max)") String jobDescription) {
}
