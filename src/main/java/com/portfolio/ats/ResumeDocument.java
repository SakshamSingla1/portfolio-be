package com.portfolio.ats;

/**
 * What the analyzer needs from a resume file.
 *
 * @param text             extracted text in reading order, lines separated by '\n'
 * @param pageCount        number of pages
 * @param rightColumnRatio share of substantial text lines (by chars) that start in the right half of
 *                         the page; high values mean a multi-column layout most ATS parsers scramble
 */
public record ResumeDocument(String text, int pageCount, double rightColumnRatio) {
}
