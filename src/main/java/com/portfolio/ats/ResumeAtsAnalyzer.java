package com.portfolio.ats;

import com.portfolio.ats.AtsReport.Category;
import com.portfolio.ats.AtsReport.Check;
import com.portfolio.ats.AtsReport.Fix;
import com.portfolio.ats.AtsReport.Keywords;
import com.portfolio.ats.AtsReport.Stats;
import com.portfolio.ats.AtsReport.Status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic ATS-readiness score for a resume (0-100), optionally against a job description.
 *
 * <p>Five categories, each a set of explainable checks worth fixed points:
 * <ol>
 *   <li><b>ATS parsing (20)</b> - readable text layer, single-column layout, clean characters, length</li>
 *   <li><b>Contact details (10)</b> - email, phone, professional link</li>
 *   <li><b>Sections (20)</b> - the standard headings parsers look for, plus dates on roles</li>
 *   <li><b>Impact &amp; writing (25)</b> - action verbs, quantified results, weak phrases, pronouns, bullet length</li>
 *   <li><b>Keywords (25)</b> with a job description: weighted match of the skills and terms it asks for.
 *       Without one this becomes <b>Skills (15)</b>: breadth of recognised skills.</li>
 * </ol>
 * The score is points earned / points possible, so the two modes stay comparable.
 * No network calls and no AI: the same input always gets the same score.
 */
public final class ResumeAtsAnalyzer {

    private static final int MAX_JD_CHARS = 20_000;

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE_CANDIDATE = Pattern.compile("\\+?\\(?\\d[\\d\\s().-]{8,18}\\d");
    private static final Pattern URL = Pattern.compile(
            "(?i)\\b(?:https?://|www\\.)\\S+|\\b[a-z0-9-]+\\.(?:dev|io|me|app|com|in|net|org|site|tech|co)(?:/\\S*)?\\b");
    private static final Pattern YEAR = Pattern.compile("\\b(?:19[89]\\d|20[0-4]\\d)\\b");
    private static final Pattern MONTH_YEAR = Pattern.compile(
            "(?i)\\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\s*'?\\d{2,4}\\b|\\b\\d{1,2}/\\d{2,4}\\b");
    private static final Pattern PRESENT = Pattern.compile("(?i)\\b(present|current|now|till date|to date)\\b");
    private static final Pattern QUANTIFIED = Pattern.compile(
            "(?i)(?:[$€£₹]\\s?\\d)|(?:\\d+(?:[.,]\\d+)?\\s?(?:%|percent|x\\b|k\\b|m\\b|mn\\b|bn\\b|cr\\b|crore|lakh|million|billion|\\+))"
                    + "|(?:\\b\\d+(?:[.,]\\d+)?\\s+(?:users|customers|clients|people|engineers|developers|members|hours|hrs|days|weeks|months|ms|seconds|requests|transactions|projects|services|countries|cities|teams|stores|apps|downloads|orders|tickets|leads)\\b)");
    private static final Pattern ANY_NUMBER = Pattern.compile("(?<![A-Za-z])\\d+(?:[.,]\\d+)?");
    private static final Pattern PRONOUN = Pattern.compile("\\b(I|me|my|mine|myself)\\b|(?i)\\b(we|our)\\b");
    private static final Pattern BULLET_START = Pattern.compile("^[\\u2022\\u25CF\\u25AA\\u25E6\\u2023\\u25A0\\u25A1\\u27A2\\u27A4\\u25BA\\u2713\\u2714\\u00B7\\u2219\\u25C6\\u2666\\u2756\\uF0A7\\uF0B7\\uF0D8\\uF076*\\-\\u2013\\u2014>]\\s*");
    private static final Set<String> NOT_VERBS = Set.of("based", "skilled", "experienced", "detailed", "dedicated",
            "motivated", "talented", "advanced", "certified", "related", "red", "bed", "need", "speed", "seed",
            "worked", "helped", "assisted", "participated", "involved", "tasked", "exposed", "interested");

    private ResumeAtsAnalyzer() {
    }

    // ══════════════════════════════════════════════════════════════════════════════════════
    //  entry point
    // ══════════════════════════════════════════════════════════════════════════════════════

    public static AtsReport analyze(ResumeDocument doc, String jobDescription) {
        String raw = doc.text() == null ? "" : doc.text().replace("\r", "");
        List<String> lines = new ArrayList<>();
        for (String l : raw.split("\n")) {
            String t = l.strip();
            if (!t.isEmpty()) lines.add(t);
        }
        String norm = normalise(raw);
        int pages = Math.max(1, doc.pageCount());
        int words = countWords(raw);

        Map<String, int[]> sections = findSections(lines);          // name -> {startLine, endLine}
        List<String> statements = statements(lines, sections);
        int bulletCount = (int) lines.stream().filter(l -> BULLET_START.matcher(l).find()).count();

        List<Category> categories = new ArrayList<>();
        categories.add(parsing(raw, pages, words, doc.rightColumnRatio()));
        categories.add(contact(raw));
        categories.add(sections(sections, raw));
        ImpactResult impact = impact(statements, raw, bulletCount);
        categories.add(impact.category);

        List<String> skillsFound = skillsIn(norm);
        String jd = jobDescription == null ? "" : jobDescription.strip();
        if (jd.length() > MAX_JD_CHARS) jd = jd.substring(0, MAX_JD_CHARS);
        JobTerms terms = jd.isEmpty() ? null : jobTerms(jd);
        boolean jobMatched = terms != null && terms.size() >= 3;

        Keywords keywords;
        if (jobMatched) {
            KeywordResult kr = keywordMatch(terms, norm, skillsFound);
            categories.add(kr.category);
            keywords = kr.keywords;
        } else {
            categories.add(skillsBreadth(skillsFound, !jd.isEmpty()));
            keywords = new Keywords(0, List.of(), List.of(), skillsFound);
        }

        int earned = categories.stream().mapToInt(Category::score).sum();
        int max = categories.stream().mapToInt(Category::maxScore).sum();
        int score = max == 0 ? 0 : (int) Math.round(100.0 * earned / max);
        boolean unreadable = categories.get(0).checks().stream()
                .anyMatch(c -> c.key().equals("text") && c.status() == Status.FAIL);
        if (unreadable) score = Math.min(score, 20);   // an ATS sees an empty resume; nothing else matters yet

        List<Fix> fixes = new ArrayList<>();
        for (Category c : categories) {
            for (Check ch : c.checks()) {
                if (ch.status() != Status.PASS && ch.tip() != null) {
                    fixes.add(new Fix(c.label(), ch.label(), ch.tip(), ch.maxPoints() - ch.points()));
                }
            }
        }
        // biggest wins first, but an unreadable file is always the first thing to fix
        fixes.sort(Comparator.comparing((Fix f) -> !f.label().equals("Readable text") || !unreadable)
                .thenComparing(Comparator.comparingInt(Fix::pointsAvailable).reversed()));
        if (fixes.size() > 5) fixes = new ArrayList<>(fixes.subList(0, 5));

        Stats stats = new Stats(pages, words, bulletCount, impact.quantified, impact.actionPercent,
                skillsFound.size(), sections.size());
        return new AtsReport(score, grade(score), verdict(score, jobMatched, keywords), jobMatched,
                categories, fixes, keywords, stats, Instant.now());
    }

    // ══════════════════════════════════════════════════════════════════════════════════════
    //  categories
    // ══════════════════════════════════════════════════════════════════════════════════════

    private static Category parsing(String raw, int pages, int words, double rightColumnRatio) {
        List<Check> checks = new ArrayList<>();

        int visible = 0;
        int garbled = 0;
        boolean lineStart = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\n') { lineStart = true; continue; }
            if (Character.isWhitespace(c)) continue;
            visible++;
            boolean privateUse = c >= '' && c <= '';
            if (c == '�' || (Character.isISOControl(c)) || (privateUse && !lineStart)) garbled++;
            lineStart = false;
        }
        int perPage = visible / pages;
        if (perPage >= 300) {
            checks.add(check("text", "Readable text", Status.PASS, 8, 8,
                    "The PDF has a real text layer (" + perPage + " characters a page).", null));
        } else if (perPage >= 100) {
            checks.add(check("text", "Readable text", Status.WARN, 4, 8,
                    "Only " + perPage + " readable characters a page. Parts may be images or text in graphics.",
                    "Make sure all text is real text, not part of an image or a design graphic."));
        } else {
            checks.add(check("text", "Readable text", Status.FAIL, 0, 8,
                    "Almost no text could be read. This looks like a scanned or image-only PDF.",
                    "Export the resume from Word, Google Docs or a resume builder as a text PDF. ATS software can't read scans."));
        }

        if (rightColumnRatio <= 0.15) {
            checks.add(check("layout", "Single-column layout", Status.PASS, 5, 5,
                    "Text reads top to bottom in one column.", null));
        } else if (rightColumnRatio <= 0.3) {
            checks.add(check("layout", "Single-column layout", Status.WARN, 2, 5,
                    "Some content sits in a second column.",
                    "Move sidebar content (skills, contact) into the main column. Many ATS read columns out of order."));
        } else {
            checks.add(check("layout", "Single-column layout", Status.FAIL, 0, 5,
                    "This looks like a two-column layout.",
                    "Switch to a single-column template. ATS often merge the columns line by line and scramble your text."));
        }

        double garbledRatio = visible == 0 ? 0 : (double) garbled / visible;
        if (garbledRatio < 0.005) {
            checks.add(check("chars", "Clean characters", Status.PASS, 3, 3, "No unreadable symbols found.", null));
        } else if (garbledRatio < 0.02) {
            checks.add(check("chars", "Clean characters", Status.WARN, 1, 3,
                    "A few characters didn't extract cleanly (icons or special fonts).",
                    "Replace icon fonts and decorative symbols with plain text labels like \"Email:\"."));
        } else {
            checks.add(check("chars", "Clean characters", Status.FAIL, 0, 3,
                    "Many characters came out garbled, usually from icon fonts or unusual fonts.",
                    "Use a standard font (Calibri, Arial, Garamond, Inter) and remove icon fonts."));
        }

        if (pages <= 2 && words >= 250 && words <= 1100) {
            checks.add(check("length", "Length", Status.PASS, 4, 4,
                    pages + (pages == 1 ? " page" : " pages") + ", " + words + " words.", null));
        } else if (pages > 3 || words < 150) {
            checks.add(check("length", "Length", Status.FAIL, 0, 4,
                    pages + (pages == 1 ? " page" : " pages") + ", " + words + " words.",
                    words < 150 ? "Add more detail: describe your roles, projects and results (aim for 400-800 words)."
                            : "Cut to 1-2 pages. Keep the last 10 years and the most relevant work."));
        } else {
            checks.add(check("length", "Length", Status.WARN, 2, 4,
                    pages + (pages == 1 ? " page" : " pages") + ", " + words + " words.",
                    pages > 2 ? "Aim for 1-2 pages; trim older or less relevant roles."
                            : words < 250 ? "Add more detail on your work and results (aim for 400-800 words)."
                            : "Tighten the wording; over 1,100 words is long for most roles."));
        }
        return category("parsing", "ATS parsing", checks);
    }

    private static Category contact(String raw) {
        List<Check> checks = new ArrayList<>();
        boolean email = EMAIL.matcher(raw).find();
        checks.add(email
                ? check("email", "Email address", Status.PASS, 4, 4, "Found an email address.", null)
                : check("email", "Email address", Status.FAIL, 0, 4, "No email address found.",
                "Add your email as plain text near the top (not inside an icon or image)."));

        boolean phone = false;
        Matcher m = PHONE_CANDIDATE.matcher(raw);
        while (m.find()) {
            String digits = m.group().replaceAll("\\D", "");
            boolean yearRange = m.group().matches(".*\\b(19|20)\\d\\d\\s*[-–/]\\s*(19|20)\\d\\d.*");
            if (digits.length() >= 10 && digits.length() <= 13 && !yearRange) {
                phone = true;
                break;
            }
        }
        checks.add(phone
                ? check("phone", "Phone number", Status.PASS, 3, 3, "Found a phone number.", null)
                : check("phone", "Phone number", Status.FAIL, 0, 3, "No phone number found.",
                "Add a phone number with country code, e.g. +91 98765 43210."));

        String lower = raw.toLowerCase(Locale.ROOT);
        boolean linkedin = lower.contains("linkedin");
        String withoutEmails = EMAIL.matcher(raw).replaceAll(" ");   // "name@site.com" is not a website
        boolean otherLink = lower.contains("github.com") || URL.matcher(withoutEmails).find();
        if (linkedin) {
            checks.add(check("links", "Professional link", Status.PASS, 3, 3, "LinkedIn profile included.", null));
        } else if (otherLink) {
            checks.add(check("links", "Professional link", Status.WARN, 2, 3, "Has a link, but no LinkedIn.",
                    "Add your LinkedIn URL. Recruiters check it right after the ATS."));
        } else {
            checks.add(check("links", "Professional link", Status.FAIL, 0, 3, "No LinkedIn, GitHub or portfolio link.",
                    "Add your LinkedIn and portfolio links as plain URLs."));
        }
        return category("contact", "Contact details", checks);
    }

    private static Category sections(Map<String, int[]> found, String raw) {
        List<Check> checks = new ArrayList<>();
        checks.add(sectionCheck(found, "experience", "Experience section", 5, true,
                "Add a section titled \"Experience\" or \"Work Experience\". ATS look for that exact heading."));
        checks.add(sectionCheck(found, "education", "Education section", 4, true,
                "Add an \"Education\" section with your degree, institution and years."));
        checks.add(sectionCheck(found, "skills", "Skills section", 4, true,
                "Add a \"Skills\" section listing your tools and technologies. It's where ATS look first for keywords."));
        checks.add(sectionCheck(found, "summary", "Summary", 2, false,
                "Add a 2-3 line \"Summary\" at the top with your role, years of experience and core skills."));
        checks.add(sectionCheck(found, "projects", "Projects", 2, false,
                "A \"Projects\" section helps, especially early in your career."));
        checks.add(sectionCheck(found, "certifications", "Certifications or achievements", 1, false,
                "List certifications or awards in their own section if you have any."));

        int years = count(YEAR, raw);
        int monthYears = count(MONTH_YEAR, raw);
        boolean present = PRESENT.matcher(raw).find();
        if (years + monthYears >= 4 || (years >= 2 && present)) {
            checks.add(check("dates", "Dates on roles", Status.PASS, 2, 2, "Roles and education have dates.", null));
        } else if (years >= 1) {
            checks.add(check("dates", "Dates on roles", Status.WARN, 1, 2, "Only a few dates found.",
                    "Give every role a start and end date (e.g. \"Jan 2022 – Present\")."));
        } else {
            checks.add(check("dates", "Dates on roles", Status.FAIL, 0, 2, "No dates found.",
                    "Add start and end dates to each role and degree. ATS use them to calculate experience."));
        }
        return category("sections", "Sections", checks);
    }

    private record ImpactResult(Category category, int quantified, int actionPercent) {
    }

    private static ImpactResult impact(List<String> statements, String raw, int bulletCount) {
        List<Check> checks = new ArrayList<>();
        int n = statements.size();

        int action = 0;
        int quantified = 0;
        int totalWords = 0;
        for (String s : statements) {
            String first = firstWord(s);
            if (AtsDictionary.ACTION_VERBS.contains(first)
                    || (first.length() > 4 && first.endsWith("ed") && !NOT_VERBS.contains(first))) {
                action++;
            }
            if (isQuantified(s)) quantified++;
            totalWords += countWords(s);
        }
        int actionPct = n == 0 ? 0 : Math.round(100f * action / n);
        int quantPct = n == 0 ? 0 : Math.round(100f * quantified / n);

        if (n == 0) {
            checks.add(check("bullets", "Bullet points", Status.FAIL, 0, 3, "No bullet points or role descriptions found.",
                    "Describe each role in 3-6 bullet points of what you did and achieved."));
        } else if (bulletCount < 3) {
            checks.add(check("bullets", "Bullet points", Status.WARN, 1, 3, "Roles are written as paragraphs.",
                    "Break paragraphs into bullet points. ATS and recruiters scan bullets far more easily."));
        } else {
            int avg = totalWords / n;
            boolean goodLen = avg >= 8 && avg <= 32;
            checks.add(check("bullets", "Bullet points", goodLen ? Status.PASS : Status.WARN, goodLen ? 3 : 2, 3,
                    bulletCount + " bullets, about " + avg + " words each.",
                    goodLen ? null : avg < 8 ? "Bullets are very short. Add what you did, how, and the result."
                            : "Bullets are long. Keep each to one or two lines."));
        }

        if (n == 0 || actionPct < 35) {
            checks.add(check("verbs", "Action verbs", Status.FAIL, n == 0 ? 0 : 1, 7,
                    n == 0 ? "Nothing to check yet." : actionPct + "% of bullets start with a strong verb.",
                    "Start bullets with verbs like Built, Led, Reduced, Launched, Automated instead of \"Responsible for\"."));
        } else if (actionPct < 60) {
            checks.add(check("verbs", "Action verbs", Status.WARN, 4, 7, actionPct + "% of bullets start with a strong verb.",
                    "Rewrite the rest to lead with a verb: \"Built…\", \"Cut…\", \"Led…\"."));
        } else {
            checks.add(check("verbs", "Action verbs", Status.PASS, 7, 7, actionPct + "% of bullets start with a strong verb.", null));
        }

        if (quantified >= 5 || (n > 0 && quantPct >= 30)) {
            checks.add(check("numbers", "Quantified results", Status.PASS, 8, 8,
                    quantified + " bullets include numbers (" + quantPct + "%).", null));
        } else if (quantified >= 2 || quantPct >= 15) {
            checks.add(check("numbers", "Quantified results", Status.WARN, 4, 8,
                    quantified + " bullets include numbers (" + quantPct + "%).",
                    "Add numbers to more bullets: % improvement, time saved, users, revenue, team size."));
        } else {
            checks.add(check("numbers", "Quantified results", Status.FAIL, 0, 8,
                    quantified == 1 ? "Only 1 bullet includes a number." : "No bullets include measurable results.",
                    "Show impact with numbers, e.g. \"Cut page load time by 40%\" or \"Served 2M users\"."));
        }

        String norm = normalise(raw);
        List<String> weakFound = new ArrayList<>();
        int weak = 0;
        for (String p : AtsDictionary.WEAK_PHRASES) {
            int c = occurrences(norm, " " + p + " ");
            if (c > 0) {
                weak += c;
                weakFound.add("\"" + p + "\"");
            }
        }
        if (weak == 0) {
            checks.add(check("weak", "Weak phrases", Status.PASS, 4, 4, "No filler phrases like \"responsible for\".", null));
        } else if (weak <= 2) {
            checks.add(check("weak", "Weak phrases", Status.WARN, 2, 4, "Found " + String.join(", ", weakFound) + ".",
                    "Replace duty phrases with what you achieved: \"Responsible for testing\" → \"Raised test coverage to 85%\"."));
        } else {
            checks.add(check("weak", "Weak phrases", Status.FAIL, 0, 4,
                    "Found " + weak + " filler phrases: " + String.join(", ", weakFound.subList(0, Math.min(4, weakFound.size()))) + ".",
                    "Swap \"responsible for\" / \"worked on\" for results-first bullets that start with a verb."));
        }

        int pronouns = count(PRONOUN, raw);
        if (pronouns <= 1) {
            checks.add(check("pronouns", "No personal pronouns", Status.PASS, 3, 3, "Written in the standard implied first person.", null));
        } else if (pronouns <= 4) {
            checks.add(check("pronouns", "No personal pronouns", Status.WARN, 1, 3, pronouns + " uses of I / my / we.",
                    "Drop \"I\" and \"my\": write \"Led the migration\", not \"I led the migration\"."));
        } else {
            checks.add(check("pronouns", "No personal pronouns", Status.FAIL, 0, 3, pronouns + " uses of I / my / we.",
                    "Remove personal pronouns throughout. Resumes use implied first person."));
        }

        return new ImpactResult(category("impact", "Impact & writing", checks), quantified, actionPct);
    }

    private static Category skillsBreadth(List<String> skills, boolean jdTooShort) {
        int n = skills.size();
        Check c;
        String tipBase = jdTooShort
                ? "Paste the full job description (responsibilities and requirements) to get a keyword match."
                : "Paste a job description to see exactly which keywords that role needs.";
        if (n >= 12) {
            c = check("skills", "Recognised skills", Status.PASS, 15, 15, n + " skills an ATS will recognise.", null);
        } else if (n >= 8) {
            c = check("skills", "Recognised skills", Status.WARN, 11, 15, n + " recognised skills.",
                    "List more of the tools and methods you actually use, spelled the standard way (e.g. \"PostgreSQL\", \"CI/CD\"). " + tipBase);
        } else if (n >= 4) {
            c = check("skills", "Recognised skills", Status.WARN, 7, 15, "Only " + n + " recognised skills.",
                    "Add a Skills section with the specific technologies, tools and methods you use. " + tipBase);
        } else {
            c = check("skills", "Recognised skills", Status.FAIL, 2, 15, "Only " + n + " recognised skills.",
                    "ATS rank resumes on skill keywords. List your tools and technologies by name. " + tipBase);
        }
        return category("skills", "Skills", List.of(c));
    }

    private record KeywordResult(Category category, Keywords keywords) {
    }

    private static KeywordResult keywordMatch(JobTerms terms, String resumeNorm, List<String> resumeSkills) {
        Set<String> resumeStems = new HashSet<>();
        for (String t : resumeNorm.trim().split(" ")) if (!t.isEmpty()) resumeStems.add(stem(t));

        List<Map.Entry<String, Integer>> all = new ArrayList<>();
        all.addAll(terms.skills.entrySet());
        all.addAll(terms.extras.entrySet());
        all.sort((a, b) -> b.getValue() - a.getValue());

        int total = 0;
        int got = 0;
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Set<String> resumeSkillSet = new HashSet<>(resumeSkills);
        for (Map.Entry<String, Integer> e : all) {
            String term = e.getKey();
            int w = e.getValue();
            total += w;
            boolean hit = terms.skills.containsKey(term)
                    ? resumeSkillSet.contains(term)
                    : extraTermPresent(term, resumeNorm, resumeStems);
            if (hit) {
                got += w;
                matched.add(term);
            } else {
                missing.add(term);
            }
        }
        double pct = total == 0 ? 0 : (double) got / total;
        int matchPercent = (int) Math.round(pct * 100);
        int points = (int) Math.round(25 * Math.min(1.0, pct / 0.8));
        Status st = matchPercent >= 70 ? Status.PASS : matchPercent >= 45 ? Status.WARN : Status.FAIL;
        String missingList = String.join(", ", missing.subList(0, Math.min(6, missing.size())));
        Check c = check("match", "Job keyword match", st, points, 25,
                "Mentions " + matched.size() + " of " + (matched.size() + missing.size()) + " keywords from the job (" + matchPercent + "% by importance).",
                st == Status.PASS ? (missing.isEmpty() ? null : "Also work in, where true: " + missingList + ".")
                        : "Add the job's keywords you genuinely have, in your Skills section and bullets: " + missingList + ".");
        if (st == Status.PASS && missing.isEmpty()) {
            c = new Check(c.key(), c.label(), c.status(), c.points(), c.maxPoints(), c.detail(), null);
        }
        if (missing.size() > 15) missing = new ArrayList<>(missing.subList(0, 15));
        return new KeywordResult(category("keywords", "Job keywords", List.of(c)),
                new Keywords(matchPercent, matched, missing, resumeSkills));
    }

    // ══════════════════════════════════════════════════════════════════════════════════════
    //  job description terms
    // ══════════════════════════════════════════════════════════════════════════════════════

    private static final class JobTerms {
        final Map<String, Integer> skills = new LinkedHashMap<>();   // canonical skill -> weight (2-3)
        final Map<String, Integer> extras = new LinkedHashMap<>();   // mined term -> weight (1)

        int size() {
            return skills.size() + extras.size();
        }
    }

    private static JobTerms jobTerms(String jd) {
        JobTerms out = new JobTerms();
        String norm = normalise(jd);
        Set<String> skillTokens = new HashSet<>();
        for (Map.Entry<String, List<String>> e : AtsDictionary.SKILLS.entrySet()) {
            int hits = 0;
            for (String v : e.getValue()) hits += occurrences(norm, " " + normalise(v).trim() + " ");
            if (hits > 0) {
                out.skills.put(e.getKey(), hits >= 2 ? 3 : 2);
                for (String v : e.getValue()) skillTokens.addAll(List.of(normalise(v).trim().split(" ")));
            }
        }

        // Mine other repeated terms (domain words like "payments", "compliance", "onboarding").
        String[] toks = norm.trim().split(" ");
        Map<String, Integer> uni = new HashMap<>();
        Map<String, Integer> bi = new HashMap<>();
        for (int i = 0; i < toks.length; i++) {
            String t = toks[i];
            if (!useful(t) || skillTokens.contains(t)) continue;
            uni.merge(t, 1, Integer::sum);
            if (i + 1 < toks.length && useful(toks[i + 1]) && !skillTokens.contains(toks[i + 1])) {
                bi.merge(t + " " + toks[i + 1], 1, Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> cands = new ArrayList<>();
        Set<String> coveredByBigram = new HashSet<>();
        bi.entrySet().stream().filter(e -> e.getValue() >= 2)
                .sorted((a, b) -> b.getValue() - a.getValue()).limit(5)
                .forEach(e -> {
                    cands.add(Map.entry(e.getKey(), e.getValue() + 1));
                    coveredByBigram.addAll(List.of(e.getKey().split(" ")));
                });
        uni.entrySet().stream().filter(e -> e.getValue() >= 2 && !coveredByBigram.contains(e.getKey()))
                .sorted((a, b) -> b.getValue() - a.getValue()).limit(12)
                .forEach(cands::add);
        cands.sort((a, b) -> b.getValue() - a.getValue());
        for (Map.Entry<String, Integer> e : cands) {
            if (out.extras.size() >= 12) break;
            out.extras.put(e.getKey(), 1);
        }
        return out;
    }

    private static boolean useful(String t) {
        return t.length() >= 3 && !t.matches("[\\d.+#/-]+") && !AtsDictionary.STOPWORDS.contains(t)
                && !AtsDictionary.JOB_AD_FILLER.contains(t) && !t.contains("@") && !t.contains("/");
    }

    private static boolean extraTermPresent(String term, String resumeNorm, Set<String> resumeStems) {
        if (resumeNorm.contains(" " + term + " ")) return true;
        for (String part : term.split(" ")) {
            if (!resumeStems.contains(stem(part))) return false;
        }
        return true;
    }

    // ══════════════════════════════════════════════════════════════════════════════════════
    //  text helpers
    // ══════════════════════════════════════════════════════════════════════════════════════

    /** Lowercase, keep the characters skill names use (+ # . / -), collapse spaces, pad with spaces. */
    static String normalise(String s) {
        String t = s.toLowerCase(Locale.ROOT)
                .replace('’', '\'')
                .replaceAll("[\\u2013\\u2014]", " ")
                .replaceAll("[^a-z0-9+#./\\-' ]", " ")
                .replaceAll("\\.(?=\\s|$)", " ")    // sentence full stops, not "node.js"
                .replaceAll("(?<=\\s|^)[./\\-']+|[./\\-']+(?=\\s|$)", " ")
                .replaceAll("\\s+", " ");
        return " " + t.trim() + " ";
    }

    private static List<String> skillsIn(String norm) {
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : AtsDictionary.SKILLS.entrySet()) {
            for (String v : e.getValue()) {
                if (norm.contains(" " + normalise(v).trim() + " ")) {
                    found.add(e.getKey());
                    break;
                }
            }
        }
        return found;
    }

    /** Finds section headings: short lines that are (or start with) a known heading. */
    private static Map<String, int[]> findSections(List<String> lines) {
        List<Map.Entry<String, Integer>> heads = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.length() > 45 || BULLET_START.matcher(line).find()) continue;
            String clean = line.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim();
            if (clean.isEmpty()) continue;
            int wordsInLine = clean.split(" ").length;
            if (wordsInLine > 5) continue;
            boolean shouty = line.equals(line.toUpperCase(Locale.ROOT)) && line.chars().anyMatch(Character::isLetter);
            boolean colon = line.endsWith(":");
            for (Map.Entry<String, List<String>> e : AtsDictionary.SECTIONS.entrySet()) {
                if (seen.contains(e.getKey())) continue;
                boolean hit = false;
                for (String syn : e.getValue()) {
                    if (clean.equals(syn) || clean.equals(syn + " and") ||
                            (clean.startsWith(syn + " ") && wordsInLine <= 4 && (shouty || colon))) {
                        hit = true;
                        break;
                    }
                }
                if (hit) {
                    heads.add(Map.entry(e.getKey(), i));
                    seen.add(e.getKey());
                    break;
                }
            }
        }
        Map<String, int[]> out = new LinkedHashMap<>();
        for (int h = 0; h < heads.size(); h++) {
            int start = heads.get(h).getValue() + 1;
            int end = h + 1 < heads.size() ? heads.get(h + 1).getValue() : lines.size();
            out.put(heads.get(h).getKey(), new int[]{start, end});
        }
        return out;
    }

    /**
     * The "statements" judged for impact: bullet points (with wrapped continuation lines joined
     * back on), or, if the resume has almost no bullets, the sentences inside Experience/Projects.
     */
    private static List<String> statements(List<String> lines, Map<String, int[]> sections) {
        List<String> bullets = new ArrayList<>();
        Set<Integer> headingLines = new HashSet<>();
        for (int[] r : sections.values()) headingLines.add(r[0] - 1);
        StringBuilder cur = null;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            Matcher bm = BULLET_START.matcher(l);
            if (bm.find() && l.length() - bm.end() > 3) {
                if (cur != null) bullets.add(cur.toString());
                cur = new StringBuilder(l.substring(bm.end()).strip());
            } else if (cur != null && !headingLines.contains(i) && continuation(l, cur)) {
                cur.append(' ').append(l);
            } else if (cur != null) {
                bullets.add(cur.toString());
                cur = null;
            }
        }
        if (cur != null) bullets.add(cur.toString());
        if (bullets.size() >= 3) return bullets;

        List<String> out = new ArrayList<>(bullets);
        for (String key : List.of("experience", "projects")) {
            int[] r = sections.get(key);
            if (r == null) continue;
            for (int i = r[0]; i < r[1]; i++) {
                String l = lines.get(i);
                if (countWords(l) >= 6 && !YEAR.matcher(l).find()) {
                    for (String sentence : l.split("(?<=[.;])\\s+")) {
                        if (countWords(sentence) >= 5) out.add(sentence.strip());
                    }
                }
            }
        }
        return out;
    }

    private static boolean continuation(String line, StringBuilder prev) {
        if (line.isEmpty()) return false;
        char c = line.charAt(0);
        String p = prev.toString();
        boolean prevOpen = !p.endsWith(".") && !p.endsWith("!") && !p.endsWith("?");
        return (Character.isLowerCase(c) || (prevOpen && p.length() > 60 && !YEAR.matcher(line).find() && countWords(line) > 2))
                && line.length() < 160;
    }

    private static String firstWord(String s) {
        String t = s.strip().replaceFirst("^[^A-Za-z]+", "");
        int sp = 0;
        while (sp < t.length() && Character.isLetter(t.charAt(sp))) sp++;
        return t.substring(0, sp).toLowerCase(Locale.ROOT);
    }

    private static boolean isQuantified(String s) {
        if (QUANTIFIED.matcher(s).find()) return true;
        // any other number that isn't a year or part of a date, e.g. "a team of 6", "40 services"
        String noDates = MONTH_YEAR.matcher(YEAR.matcher(s).replaceAll(" ")).replaceAll(" ");
        Matcher m = ANY_NUMBER.matcher(noDates);
        while (m.find()) {
            String num = m.group().replace(",", "");
            try {
                double v = Double.parseDouble(num);
                if (v >= 2 && v < 1900) return true;
            } catch (NumberFormatException ignored) {
                // not a number after all
            }
        }
        return false;
    }

    /** Tiny suffix stripper so "payment" matches "payments" and "onboarding" matches "onboarded". */
    static String stem(String w) {
        String s = w;
        for (String suf : new String[]{"ations", "ation", "ments", "ment", "ings", "ing", "ers", "er", "ies", "ied", "es", "ed", "s"}) {
            if (s.length() > suf.length() + 3 && s.endsWith(suf)) {
                s = s.substring(0, s.length() - suf.length());
                break;
            }
        }
        return s;
    }

    private static int countWords(String s) {
        int n = 0;
        boolean in = false;
        for (int i = 0; i < s.length(); i++) {
            boolean letter = Character.isLetterOrDigit(s.charAt(i));
            if (letter && !in) n++;
            in = letter;
        }
        return n;
    }

    private static int count(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    private static int occurrences(String hay, String needle) {
        int n = 0;
        int i = hay.indexOf(needle);
        while (i >= 0) {
            n++;
            i = hay.indexOf(needle, i + needle.length() - 1);
        }
        return n;
    }

    // ══════════════════════════════════════════════════════════════════════════════════════
    //  scoring helpers
    // ══════════════════════════════════════════════════════════════════════════════════════

    private static Check check(String key, String label, Status st, int pts, int max, String detail, String tip) {
        return new Check(key, label, st, pts, max, detail, tip);
    }

    private static Check sectionCheck(Map<String, int[]> found, String key, String label, int pts, boolean required, String tip) {
        if (found.containsKey(key)) return check(key, label, Status.PASS, pts, pts, "Found.", null);
        return check(key, label, required ? Status.FAIL : Status.WARN, 0, pts, required ? "Missing." : "Not found.", tip);
    }

    private static Category category(String key, String label, List<Check> checks) {
        int s = checks.stream().mapToInt(Check::points).sum();
        int m = checks.stream().mapToInt(Check::maxPoints).sum();
        return new Category(key, label, s, m, m == 0 ? 0 : Math.round(100f * s / m), checks);
    }

    private static String grade(int score) {
        if (score >= 85) return "Excellent";
        if (score >= 70) return "Good";
        if (score >= 55) return "Fair";
        return "Needs work";
    }

    private static String verdict(int score, boolean jobMatched, Keywords k) {
        String base;
        if (score >= 85) base = "Strong resume. It should parse cleanly and rank well";
        else if (score >= 70) base = "Solid resume with a few gaps that could cost you rankings";
        else if (score >= 55) base = "Readable, but several issues will hold it back in ATS filters";
        else base = "Likely to be filtered out. Fix the top issues below first";
        if (jobMatched) base += " for this job (" + k.matchPercent() + "% keyword match)";
        return base + ".";
    }
}
