package com.portfolio.ats;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Reads a resume PDF the way an ATS does: the text layer in reading order, plus a layout signal
 * (how much substantial text sits in a second column). Uses PDFBox 2.x, which the app already
 * ships via openhtmltopdf-pdfbox.
 */
public final class ResumeTextExtractor {

    /** Resumes longer than this are scored on their first pages only. */
    private static final int MAX_PAGES = 10;

    private ResumeTextExtractor() {
    }

    public static final class UnreadablePdfException extends Exception {
        public UnreadablePdfException(String message) {
            super(message);
        }
    }

    public static ResumeDocument extract(byte[] pdf) throws UnreadablePdfException {
        try (PDDocument doc = PDDocument.load(pdf)) {
            LayoutStripper stripper = new LayoutStripper();
            stripper.setSortByPosition(false);   // content order, as most ATS read it
            stripper.setEndPage(MAX_PAGES);
            String text = stripper.getText(doc);
            return new ResumeDocument(text, doc.getNumberOfPages(), stripper.secondColumnRatio());
        } catch (InvalidPasswordException e) {
            throw new UnreadablePdfException("This PDF is password-protected. Remove the password and try again.");
        } catch (IOException e) {
            throw new UnreadablePdfException("This file couldn't be read as a PDF. Re-export it and try again.");
        }
    }

    /** Records every glyph's position so the layout can be measured after text extraction. */
    private static final class LayoutStripper extends PDFTextStripper {

        private record Glyph(int page, float x, float y, float width, float pageWidth, boolean digit) {
        }

        private final List<Glyph> glyphs = new ArrayList<>();

        LayoutStripper() throws IOException {
            super();
        }

        @Override
        protected void processTextPosition(TextPosition t) {
            super.processTextPosition(t);
            String u = t.getUnicode();
            if (u == null || u.isBlank()) return;
            glyphs.add(new Glyph(getCurrentPageNo(), t.getXDirAdj(), t.getYDirAdj(), t.getWidthDirAdj(),
                    getCurrentPage().getMediaBox().getWidth(), Character.isDigit(u.charAt(0))));
        }

        /**
         * Rebuilds text segments (runs of glyphs on one baseline without a wide gap), then measures
         * the share of characters in substantial segments that start well right of the page's
         * main left margin. Indented bullets and right-aligned dates stay under the bar; a real
         * second column or sidebar does not.
         */
        double secondColumnRatio() {
            if (glyphs.isEmpty()) return 0;
            Map<Long, List<Glyph>> rows = new TreeMap<>();
            for (Glyph g : glyphs) {
                long key = g.page() * 100_000L + Math.round(g.y() / 2.5f);
                rows.computeIfAbsent(key, k -> new ArrayList<>()).add(g);
            }
            // per row: segments as {startX / pageWidth, chars, digits}
            List<List<float[]>> rowSegments = new ArrayList<>();
            List<float[]> segments = new ArrayList<>();
            for (List<Glyph> row : rows.values()) {
                row.sort(Comparator.comparingDouble(Glyph::x));
                List<float[]> segs = new ArrayList<>();
                float pageWidth = row.get(0).pageWidth();
                float start = row.get(0).x();
                float end = start + row.get(0).width();
                int chars = 1;
                int digits = row.get(0).digit() ? 1 : 0;
                for (int i = 1; i < row.size(); i++) {
                    Glyph g = row.get(i);
                    if (g.x() - end > 14f) {           // wider than any word space: a new segment
                        segs.add(new float[]{start / pageWidth, chars, digits});
                        start = g.x();
                        chars = 0;
                        digits = 0;
                    }
                    end = Math.max(end, g.x() + g.width());
                    chars++;
                    if (g.digit()) digits++;
                }
                segs.add(new float[]{start / pageWidth, chars, digits});
                rowSegments.add(segs);
                segments.addAll(segs);
            }
            if (segments.size() < 8) return 0;

            // The page's main left margin: where most text starts (ignoring the odd stray glyph).
            List<Float> starts = segments.stream().filter(s -> s[1] >= 3).map(s -> s[0]).sorted().toList();
            if (starts.isEmpty()) return 0;
            float margin = starts.get(starts.size() / 20);

            // 1) substantial text (20+ chars) that starts well right of the margin: a second column,
            //    or the main column beside a left sidebar
            double total = 0;
            double right = 0;
            for (float[] s : segments) {
                if (s[1] < 20) continue;
                total += s[1];
                if (s[0] > margin + 0.25f) right += s[1];
            }
            double charRatio = total == 0 ? 0 : right / total;

            // 2) rows that carry a second, separate block of text far to the right (a right sidebar).
            //    Right-aligned dates, phone numbers and locations next to a job title are excluded:
            //    the block must be 8-29 chars with no digits, beside real text on the left.
            int rowsWithText = 0;
            int rowsWithRightBlock = 0;
            for (List<float[]> segs : rowSegments) {
                rowsWithText++;
                if (segs.size() < 2) continue;
                float[] first = segs.get(0);
                for (int k = 1; k < segs.size(); k++) {
                    float[] s = segs.get(k);
                    if (s[0] > margin + 0.45f && s[1] >= 8 && s[1] < 30 && s[2] == 0 && first[1] >= 8) {
                        rowsWithRightBlock++;
                        break;
                    }
                }
            }
            double rowRatio = rowsWithText == 0 ? 0 : (double) rowsWithRightBlock / rowsWithText;
            return Math.max(charRatio, rowRatio * 0.8);
        }
    }
}
