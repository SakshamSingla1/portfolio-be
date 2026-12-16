package com.portfolio.ats;

import java.time.Instant;
import java.util.List;

/** Result of {@link ResumeAtsAnalyzer}. Plain records so Jackson serialises them as-is. */
public record AtsReport(
        int score,
        String grade,
        String verdict,
        boolean jobMatched,
        List<Category> categories,
        List<Fix> topFixes,
        Keywords keywords,
        Stats stats,
        Instant analyzedAt
) {

    public enum Status { PASS, WARN, FAIL }

    public record Check(String key, String label, Status status, int points, int maxPoints, String detail, String tip) {
    }

    public record Category(String key, String label, int score, int maxScore, int percent, List<Check> checks) {
    }

    /** One improvement, ordered by how many points it is worth. */
    public record Fix(String category, String label, String tip, int pointsAvailable) {
    }

    /**
     * Keyword view. With a job description: what it asks for that the resume does / doesn't mention.
     * Without one: the recognised skills found in the resume ({@code missing} stays empty).
     */
    public record Keywords(int matchPercent, List<String> matched, List<String> missing, List<String> skillsFound) {
    }

    public record Stats(int pages, int words, int bullets, int quantifiedBullets, int actionVerbPercent,
                        int skillsFound, int sectionsFound) {
    }
}
