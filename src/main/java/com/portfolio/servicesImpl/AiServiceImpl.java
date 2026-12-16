package com.portfolio.servicesImpl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.portfolio.ai.GeminiClient;
import com.portfolio.ai.GeminiClient.Turn;
import com.portfolio.dtos.Ai.*;
import com.portfolio.dtos.DashboardDTOs.DashboardSummaryDTO;
import com.portfolio.dtos.Profile.ProfileMasterResponse;
import com.portfolio.enums.ExceptionCodeEnum;
import com.portfolio.exceptions.GenericException;
import com.portfolio.services.AiService;
import com.portfolio.services.DashboardService;
import com.portfolio.services.ProfileMasterService;
import com.portfolio.utils.Helper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiServiceImpl implements AiService {

    private final GeminiClient gemini;
    private final Helper helper;
    private final ProfileMasterService profileMasterService;
    private final DashboardService dashboardService;
    private final ObjectMapper objectMapper;

    @Value("${ai.daily-limit:60}")
    private int dailyLimit;

    /** calls used per "profileId:yyyy-mm-dd" (UTC). In-memory: resets on restart, fine for a soft budget. */
    private final Cache<String, AtomicInteger> usage = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(26)).maximumSize(50_000).build();
    private final Cache<Long, AiInsightsResponse> insightsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofHours(1)).maximumSize(10_000).build();

    /** Admin pages the AI may send people to (route -> what it is). Anything else is dropped. */
    private static final Map<String, String> ROUTES = new LinkedHashMap<>();
    static {
        ROUTES.put("/dashboard", "Dashboard overview");
        ROUTES.put("/analytics", "Visitor analytics");
        ROUTES.put("/profile", "Profile: name, title, about me, photo, availability");
        ROUTES.put("/experience", "Work experience list");
        ROUTES.put("/experience/add", "Add a work experience");
        ROUTES.put("/projects", "Projects list");
        ROUTES.put("/projects/add", "Add a project");
        ROUTES.put("/skills", "Skills list");
        ROUTES.put("/skills/add", "Add a skill");
        ROUTES.put("/education", "Education list");
        ROUTES.put("/education/add", "Add education");
        ROUTES.put("/certifications", "Certifications");
        ROUTES.put("/certifications/add", "Add a certification");
        ROUTES.put("/achievements", "Achievements");
        ROUTES.put("/achievements/add", "Add an achievement");
        ROUTES.put("/testimonials", "Testimonials");
        ROUTES.put("/testimonial-requests", "Request a testimonial from someone");
        ROUTES.put("/services", "Services offered");
        ROUTES.put("/services/add", "Add a service");
        ROUTES.put("/publications", "Publications");
        ROUTES.put("/publications/add", "Add a publication");
        ROUTES.put("/languages", "Spoken languages");
        ROUTES.put("/blogs", "Blog posts");
        ROUTES.put("/blogs/add", "Write a blog post");
        ROUTES.put("/social-links", "Social links");
        ROUTES.put("/social-links/add", "Add a social link");
        ROUTES.put("/portfolio-templates", "Choose the public portfolio template");
        ROUTES.put("/themes", "Color themes");
        ROUTES.put("/resumes", "Resume / CV");
        ROUTES.put("/messages", "Contact messages from visitors");
        ROUTES.put("/guestbook", "Guestbook entries");
        ROUTES.put("/github-integration", "GitHub integration");
        ROUTES.put("/settings", "Settings incl. SEO, banner, security");
    }

    private static final Set<String> PROPOSAL_TYPES = Set.of("UPDATE_PROFILE", "UPDATE_SEO", "UPDATE_EXPERIENCE", "UPDATE_PROJECT", "NAVIGATE");
    private static final Set<String> PROFILE_FIELDS = Set.of("title", "aboutMe", "availabilityNote");
    private static final Set<String> SEO_FIELDS = Set.of("title", "description", "keywords");
    private static final Safelist RICH = Safelist.relaxed().removeTags("img");

    private static final String PERSONA = """
            You are the AI copilot inside PortfolioOS, the admin portal of a portfolio-website builder. \
            You help ONE user improve their own public portfolio website.
            Ground rules:
            - The PORTFOLIO DATA below is the user's real data. Base everything on it.
            - Never invent employers, job titles, dates, numbers, metrics, clients or achievements that are not in the data or the user's message. \
            If a stronger version needs a fact you don't have, keep it general or ask the user for it.
            - Portfolio copy is written in first person, confident and specific, without buzzword padding.
            - Be concise and practical.""";

    // ── status ─────────────────────────────────────────────────────────────────────────────

    @Override
    public AiStatusResponse status() throws GenericException {
        Long profileId = helper.getAuthenticatedProfileId();
        return AiStatusResponse.builder()
                .enabled(gemini.isConfigured())
                .model(gemini.isConfigured() ? gemini.getModel() : null)
                .dailyLimit(dailyLimit)
                .remainingToday(remaining(profileId))
                .build();
    }

    // ── draft ──────────────────────────────────────────────────────────────────────────────

    @Override
    public AiDraftResponse draft(AiDraftRequest request) throws GenericException {
        Long profileId = helper.getAuthenticatedProfileId();
        String type = Optional.ofNullable(request.getContentType()).orElse("GENERIC").trim().toUpperCase(Locale.ROOT);
        boolean plain = "HEADLINE".equals(type);

        String task = switch (type) {
            case "BIO" -> "Write the 'About me' section of the portfolio: 2-3 short paragraphs, 90-160 words total.";
            case "HEADLINE" -> "Write a professional headline/title of at most 8 words (e.g. 'Full-Stack Engineer building payments infrastructure').";
            case "EXPERIENCE_DESCRIPTION" -> "Write the description of this work experience: one short intro sentence, then 3-5 bullet points that each start with a strong action verb and state concrete scope or impact.";
            case "PROJECT_DESCRIPTION" -> "Write this project's description: one paragraph on what it is and who it's for, then 3 bullet points on the most interesting technical decisions or results.";
            case "BLOG_POST" -> "Write or improve a blog post: a hook intro, 2-4 sections with <h2> headings, and a short conclusion. 400-900 words.";
            case "SERVICE_DESCRIPTION" -> "Write the description of a service the user offers to clients: who it's for, what's included (bullets), and the outcome.";
            case "ACHIEVEMENT_DESCRIPTION" -> "Write a 1-2 sentence description of this achievement and why it mattered.";
            case "CERTIFICATION_DESCRIPTION" -> "Write a 1-2 sentence description of what this certification covers and what it demonstrates.";
            case "EDUCATION_DESCRIPTION" -> "Write 1-3 sentences (or short bullets) on focus areas, notable coursework, projects or honours for this education entry.";
            default -> "Write the content for this field.";
        };

        String instruction = Optional.ofNullable(request.getInstruction()).filter(s -> !s.isBlank()).orElse("write it");
        String current = toPlain(request.getCurrentText(), 6000);
        String context = request.getContext() == null ? "" : request.getContext().entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isBlank())
                .map(e -> "- " + e.getKey() + ": " + truncate(toPlain(e.getValue(), 600), 600))
                .collect(Collectors.joining("\n"));

        String system = PERSONA + "\n\nPORTFOLIO DATA (JSON):\n" + snapshot(profileId, false);
        String user = "TASK: " + task + "\n"
                + "USER'S REQUEST: " + instruction + "\n"
                + (context.isBlank() ? "" : "OTHER FIELDS IN THIS FORM:\n" + context + "\n")
                + (current.isBlank() ? "The field is currently empty.\n" : "CURRENT TEXT OF THE FIELD:\n\"\"\"\n" + current + "\n\"\"\"\n")
                + (plain
                    ? "Return ONLY the finished text, plain text, no quotes, no markdown."
                    : "Return ONLY the finished content as simple HTML using <p>, <ul>, <li>, <strong>, <em>"
                      + ("BLOG_POST".equals(type) ? ", <h2>, <h3>, <blockquote>" : "")
                      + ". No markdown, no code fences, no preamble.");

        String text = metered(profileId, () -> gemini.generateText(system, List.of(new Turn("user", user)), 0.7, "BLOG_POST".equals(type) ? 4096 : 1536));
        text = stripFences(text);
        String result = plain ? truncate(toPlain(text, 200), 120) : cleanRich(text);
        return new AiDraftResponse(result);
    }

    // ── chat ───────────────────────────────────────────────────────────────────────────────

    @Override
    public AiChatResponse chat(AiChatRequest request) throws GenericException {
        Long profileId = helper.getAuthenticatedProfileId();
        ProfileMasterResponse data = profileMasterService.getByProfileId(profileId);

        String system = PERSONA + """

                You are chatting with the user in a side panel of the admin portal. Answer their question in "reply" \
                (plain text, short paragraphs or "- " bullet lines, no markdown headings, at most ~150 words).
                When a concrete change to their portfolio would help, or they ask for one, add it to "proposals". \
                The user reviews each proposal and clicks Apply themselves; you can never change anything directly, \
                so never claim you have changed or saved something. Do not propose deleting anything.
                Proposal types:
                - UPDATE_PROFILE: field is one of title (plain text, max 60 chars), aboutMe (simple HTML <p>/<ul>/<li>/<strong>), availabilityNote (plain text, max 120 chars).
                - UPDATE_SEO: field is one of title (plain, max 60 chars), description (plain, max 160 chars), keywords (comma-separated, max 12).
                - UPDATE_EXPERIENCE: targetId = the experience id from the data, field = description (simple HTML).
                - UPDATE_PROJECT: targetId = the project id from the data, field = description (simple HTML).
                - NAVIGATE: route = one of the ADMIN PAGES below, label = button text (e.g. "Add a project"). Use it for things you cannot edit (adding new items, photos, skills, themes, templates).
                Every proposal needs a one-sentence "reason". Give at most 4 proposals; give none for plain questions.
                """
                + "\nADMIN PAGES:\n" + routesList()
                + "\n\nUser is currently on: " + Optional.ofNullable(request.getCurrentRoute()).orElse("/dashboard")
                + "\n\nPORTFOLIO DATA (JSON):\n" + snapshotOf(data, profileId, false);

        List<Turn> turns = toTurns(request.getMessages());
        Map<String, Object> schema = obj(Map.of(
                "reply", str("Answer to the user"),
                "proposals", Map.of("type", "array", "maxItems", 4, "items", obj(Map.of(
                        "type", Map.of("type", "string", "enum", List.copyOf(PROPOSAL_TYPES)),
                        "targetId", Map.of("type", List.of("integer", "null")),
                        "field", Map.of("type", List.of("string", "null")),
                        "label", Map.of("type", List.of("string", "null")),
                        "proposedValue", Map.of("type", List.of("string", "null")),
                        "route", Map.of("type", List.of("string", "null")),
                        "reason", str("Why this helps, one sentence")
                ), List.of("type", "reason")))
        ), List.of("reply", "proposals"));

        JsonNode out = metered(profileId, () -> gemini.generateJson(system, turns, schema, 0.5, 4096));

        List<AiProposal> proposals = new ArrayList<>();
        for (JsonNode p : out.path("proposals")) {
            AiProposal valid = validateProposal(p, data);
            if (valid != null && proposals.size() < 4) proposals.add(valid);
        }
        String reply = toPlain(out.path("reply").asText(""), 4000);
        if (reply.isBlank()) reply = proposals.isEmpty() ? "I couldn't come up with an answer to that - could you rephrase it?" : "Here's what I'd suggest:";

        return AiChatResponse.builder().reply(reply).proposals(proposals).remainingToday(remaining(profileId)).build();
    }

    private AiProposal validateProposal(JsonNode p, ProfileMasterResponse data) {
        String type = p.path("type").asText("");
        if (!PROPOSAL_TYPES.contains(type)) return null;
        String field = p.path("field").isNull() ? null : p.path("field").asText(null);
        String proposed = p.path("proposedValue").isNull() ? null : p.path("proposedValue").asText(null);
        String reason = truncate(toPlain(p.path("reason").asText(""), 400), 300);
        String label = p.path("label").isNull() ? null : truncate(toPlain(p.path("label").asText(""), 120), 80);
        AiProposal.AiProposalBuilder b = AiProposal.builder().id(UUID.randomUUID().toString()).type(type).reason(reason);

        switch (type) {
            case "NAVIGATE" -> {
                String route = p.path("route").asText("");
                if (!ROUTES.containsKey(route)) return null;
                return b.route(route).label(label != null && !label.isBlank() ? label : ROUTES.get(route)).build();
            }
            case "UPDATE_PROFILE" -> {
                if (field == null || !PROFILE_FIELDS.contains(field) || data.getProfile() == null) return null;
                String current = switch (field) {
                    case "title" -> data.getProfile().getTitle();
                    case "aboutMe" -> data.getProfile().getAboutMe();
                    default -> data.getProfile().getAvailabilityNote();
                };
                String value = "aboutMe".equals(field) ? cleanRich(proposed) : truncate(toPlain(proposed, 400), "title".equals(field) ? 80 : 160);
                return changed(b.field(field).label(switch (field) {
                    case "title" -> "Profile title";
                    case "aboutMe" -> "About me";
                    default -> "Availability note";
                }), current, value);
            }
            case "UPDATE_SEO" -> {
                if (field == null || !SEO_FIELDS.contains(field)) return null;
                var seo = data.getSeoMeta();
                String current = seo == null ? null : switch (field) {
                    case "title" -> seo.getTitle();
                    case "description" -> seo.getDescription();
                    default -> seo.getKeywords() == null ? null : String.join(", ", seo.getKeywords());
                };
                String value = toPlain(proposed, 1000);
                value = switch (field) {
                    case "title" -> truncate(value, 70);
                    case "description" -> truncate(value, 170);
                    default -> Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isBlank())
                            .distinct().limit(12).collect(Collectors.joining(", "));
                };
                return changed(b.field(field).label("SEO " + field), current, value);
            }
            case "UPDATE_EXPERIENCE" -> {
                long id = p.path("targetId").asLong(-1);
                var exp = Optional.ofNullable(data.getExperiences()).orElse(List.of()).stream()
                        .filter(e -> e.getId() != null && e.getId() == id).findFirst().orElse(null);
                if (exp == null) return null;
                return changed(b.targetId(id).field("description")
                        .label(exp.getCompanyName() + " - " + exp.getJobTitle()), exp.getDescription(), cleanRich(proposed));
            }
            case "UPDATE_PROJECT" -> {
                long id = p.path("targetId").asLong(-1);
                var proj = Optional.ofNullable(data.getProjects()).orElse(List.of()).stream()
                        .filter(e -> e.getId() != null && e.getId() == id).findFirst().orElse(null);
                if (proj == null) return null;
                return changed(b.targetId(id).field("description").label(proj.getProjectName()), proj.getProjectDescription(), cleanRich(proposed));
            }
            default -> {
                return null;
            }
        }
    }

    /** Drops empty or no-op proposals; otherwise fills current/proposed values. */
    private AiProposal changed(AiProposal.AiProposalBuilder b, String current, String proposed) {
        if (proposed == null || toPlain(proposed, 20000).isBlank()) return null;
        if (current != null && toPlain(current, 20000).equals(toPlain(proposed, 20000))) return null;
        return b.currentValue(current == null ? "" : current).proposedValue(proposed).build();
    }

    // ── insights ───────────────────────────────────────────────────────────────────────────

    @Override
    public AiInsightsResponse insights(boolean refresh) throws GenericException {
        Long profileId = helper.getAuthenticatedProfileId();
        if (!refresh) {
            AiInsightsResponse cached = insightsCache.getIfPresent(profileId);
            if (cached != null) return cached;
        }

        String system = PERSONA + """

                Produce a short analytics + improvement briefing for the user's dashboard.
                - headline: one punchy sentence (max 12 words) about how the portfolio is doing.
                - summary: 2-3 sentences interpreting the traffic numbers (trend vs last week, where visitors come from, CV downloads). \
                If there is little or no traffic, say so kindly and focus on getting the portfolio ready.
                - wins: 0-3 short positive observations grounded in the numbers or content.
                - suggestions: 3-5 concrete, specific improvements ranked by impact (HIGH/MEDIUM/LOW), each with a short title, \
                a 1-2 sentence detail that references the user's actual content, and the admin route where they can do it.
                ADMIN PAGES:
                """ + routesList();

        String user = "PORTFOLIO DATA (JSON):\n" + snapshot(profileId, true);
        Map<String, Object> schema = obj(Map.of(
                "headline", str("One sentence"),
                "summary", str("2-3 sentences"),
                "wins", Map.of("type", "array", "maxItems", 3, "items", str("short observation")),
                "suggestions", Map.of("type", "array", "minItems", 1, "maxItems", 5, "items", obj(Map.of(
                        "title", str("short imperative title"),
                        "detail", str("1-2 sentences"),
                        "impact", Map.of("type", "string", "enum", List.of("HIGH", "MEDIUM", "LOW")),
                        "route", Map.of("type", List.of("string", "null"))
                ), List.of("title", "detail", "impact")))
        ), List.of("headline", "summary", "wins", "suggestions"));

        JsonNode out = metered(profileId, () -> gemini.generateJson(system, List.of(new Turn("user", user)), schema, 0.4, 3072));

        List<AiInsightsResponse.Suggestion> suggestions = new ArrayList<>();
        for (JsonNode s : out.path("suggestions")) {
            String route = s.path("route").asText("");
            String impact = s.path("impact").asText("MEDIUM").toUpperCase(Locale.ROOT);
            suggestions.add(AiInsightsResponse.Suggestion.builder()
                    .title(truncate(toPlain(s.path("title").asText(""), 200), 90))
                    .detail(truncate(toPlain(s.path("detail").asText(""), 600), 300))
                    .impact(Set.of("HIGH", "MEDIUM", "LOW").contains(impact) ? impact : "MEDIUM")
                    .route(ROUTES.containsKey(route) ? route : null)
                    .build());
            if (suggestions.size() == 5) break;
        }
        List<String> wins = new ArrayList<>();
        for (JsonNode w : out.path("wins")) {
            String t = truncate(toPlain(w.asText(""), 300), 200);
            if (!t.isBlank() && wins.size() < 3) wins.add(t);
        }

        AiInsightsResponse result = AiInsightsResponse.builder()
                .headline(truncate(toPlain(out.path("headline").asText(""), 200), 120))
                .summary(truncate(toPlain(out.path("summary").asText(""), 1000), 600))
                .wins(wins)
                .suggestions(suggestions)
                .generatedAt(ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .build();
        insightsCache.put(profileId, result);
        return result;
    }

    // ── command ────────────────────────────────────────────────────────────────────────────

    @Override
    public AiCommandResponse command(AiCommandRequest request) throws GenericException {
        Long profileId = helper.getAuthenticatedProfileId();
        String system = """
                You route requests typed into the command bar of a portfolio-builder admin portal.
                If the request is about going somewhere or adding/managing a kind of item, answer NAVIGATE with the single best route from the list \
                and a short label (e.g. "Add a project").
                If it asks to write, rewrite, improve, review or explain something, or asks a question, answer ASK_COPILOT.
                ADMIN PAGES:
                """ + routesList();
        Map<String, Object> schema = obj(Map.of(
                "action", Map.of("type", "string", "enum", List.of("NAVIGATE", "ASK_COPILOT")),
                "route", Map.of("type", List.of("string", "null")),
                "label", Map.of("type", List.of("string", "null"))
        ), List.of("action"));

        JsonNode out = metered(profileId, () -> gemini.generateJson(system,
                List.of(new Turn("user", truncate(request.getText(), 500))), schema, 0.0, 512));

        String route = out.path("route").asText("");
        if ("NAVIGATE".equals(out.path("action").asText()) && ROUTES.containsKey(route)) {
            String label = toPlain(out.path("label").asText(""), 120);
            return AiCommandResponse.builder().action("NAVIGATE").route(route)
                    .label(label.isBlank() ? ROUTES.get(route) : truncate(label, 60)).build();
        }
        return AiCommandResponse.builder().action("ASK_COPILOT").build();
    }

    // ── grounding snapshot ─────────────────────────────────────────────────────────────────

    private String snapshot(Long profileId, boolean withAnalytics) throws GenericException {
        return snapshotOf(profileMasterService.getByProfileId(profileId), profileId, withAnalytics);
    }

    /** Compact JSON of the user's portfolio (and optionally analytics) for the model to ground on. */
    private String snapshotOf(ProfileMasterResponse d, Long profileId, boolean withAnalytics) {
        Map<String, Object> s = new LinkedHashMap<>();
        var p = d.getProfile();
        if (p != null) {
            Map<String, Object> profile = new LinkedHashMap<>();
            profile.put("fullName", p.getFullName());
            profile.put("title", p.getTitle());
            profile.put("aboutMe", toPlain(p.getAboutMe(), 2000));
            profile.put("location", p.getLocation());
            profile.put("availableForWork", p.isAvailableForWork());
            profile.put("availabilityNote", p.getAvailabilityNote());
            profile.put("hasProfilePhoto", p.getProfileImageUrl() != null && !p.getProfileImageUrl().isBlank());
            profile.put("template", d.getTemplateKey());
            s.put("profile", profile);
        }
        s.put("experiences", list(d.getExperiences(), 15, e -> map(
                "id", e.getId(), "company", e.getCompanyName(), "jobTitle", e.getJobTitle(),
                "start", e.getStartDate(), "end", e.getEndDate(), "status", String.valueOf(e.getEmploymentStatus()),
                "skills", e.getSkills() == null ? List.of() : e.getSkills().stream().map(sk -> sk.getLogoName()).filter(Objects::nonNull).limit(12).toList(),
                "description", toPlain(e.getDescription(), 900))));
        s.put("projects", list(d.getProjects(), 20, pr -> map(
                "id", pr.getId(), "name", pr.getProjectName(), "status", String.valueOf(pr.getWorkStatus()),
                "link", pr.getProjectLink(), "hasImages", pr.getProjectImages() != null && !pr.getProjectImages().isEmpty(),
                "description", toPlain(pr.getProjectDescription(), 900))));
        s.put("skills", list(d.getSkills(), 60, sk -> sk.getLogoName() + " (" + sk.getCategory() + ", " + sk.getLevel() + ")"));
        s.put("education", list(d.getEducations(), 8, ed -> map(
                "institution", ed.getInstitution(), "degree", String.valueOf(ed.getDegree()), "field", ed.getFieldOfStudy(),
                "years", ed.getStartYear() + "-" + ed.getEndYear())));
        s.put("certifications", list(d.getCertifications(), 15, c -> c.getTitle() + " - " + c.getIssuer()));
        s.put("achievements", list(d.getAchievements(), 15, a -> a.getTitle() + (a.getIssuer() != null ? " - " + a.getIssuer() : "")));
        s.put("services", list(d.getServices(), 10, sv -> sv.getTitle()));
        s.put("publicationsCount", d.getPublications() == null ? 0 : d.getPublications().size());
        s.put("testimonialsCount", d.getTestimonials() == null ? 0 : d.getTestimonials().size());
        s.put("languagesCount", d.getLanguages() == null ? 0 : d.getLanguages().size());
        s.put("socialLinksCount", d.getSocialLinks() == null ? 0 : d.getSocialLinks().size());
        s.put("githubConnected", d.getGithubStats() != null);
        if (d.getSeoMeta() != null) {
            s.put("seo", map("title", d.getSeoMeta().getTitle(), "description", d.getSeoMeta().getDescription(),
                    "keywords", d.getSeoMeta().getKeywords()));
        } else {
            s.put("seo", "not set");
        }

        if (withAnalytics) {
            try {
                DashboardSummaryDTO dash = dashboardService.getDashboardSummary(profileId);
                if (dash.getViewStats() != null) {
                    var v = dash.getViewStats();
                    s.put("traffic", map(
                            "totalViews", v.getTotalViews(), "viewsToday", v.getViewsToday(),
                            "viewsThisWeek", v.getViewsThisWeek(), "viewsLastWeek", v.getViewsLastWeek(),
                            "viewsThisMonth", v.getViewsThisMonth(), "uniqueVisitors", v.getUniqueVisitors(),
                            "cvDownloads", v.getResumeDownloads(),
                            "topLocations", top(v.getLocationBreakdown()), "topReferrers", top(v.getReferrerBreakdown()),
                            "devices", v.getDeviceBreakdown()));
                }
                if (dash.getProfileCompletion() != null) {
                    s.put("completion", map("percentage", dash.getProfileCompletion().getPercentage(),
                            "missingSections", dash.getProfileCompletion().getMissingSections()));
                }
                if (dash.getStats() != null) {
                    s.put("messages", map("total", dash.getStats().getTotalMessages(), "unread", dash.getStats().getUnreadMessages()));
                }
            } catch (Exception e) {
                log.warn("Dashboard summary unavailable for AI insights: {}", e.getMessage());
            }
        }

        try {
            return truncate(objectMapper.writeValueAsString(s), 30_000);
        } catch (Exception e) {
            return "{}";
        }
    }

    // ── usage metering ─────────────────────────────────────────────────────────────────────

    @FunctionalInterface
    private interface AiCall<T> {
        T run() throws GenericException;
    }

    /** Counts one call against the user's daily budget; refunds it if the call fails. */
    private <T> T metered(Long profileId, AiCall<T> call) throws GenericException {
        AtomicInteger used = usage.get(usageKey(profileId), k -> new AtomicInteger());
        if (used.incrementAndGet() > dailyLimit) {
            used.decrementAndGet();
            throw new GenericException(ExceptionCodeEnum.AI_DAILY_LIMIT_REACHED,
                    "You've used all " + dailyLimit + " AI requests for today. The limit resets at midnight UTC");
        }
        try {
            return call.run();
        } catch (GenericException | RuntimeException e) {
            used.decrementAndGet();
            throw e;
        }
    }

    private int remaining(Long profileId) {
        AtomicInteger used = usage.getIfPresent(usageKey(profileId));
        return Math.max(0, dailyLimit - (used == null ? 0 : used.get()));
    }

    private String usageKey(Long profileId) {
        return profileId + ":" + LocalDate.now(ZoneOffset.UTC);
    }

    // ── helpers ────────────────────────────────────────────────────────────────────────────

    private List<Turn> toTurns(List<AiChatMessage> messages) {
        List<AiChatMessage> recent = messages.size() > 12 ? messages.subList(messages.size() - 12, messages.size()) : messages;
        List<Turn> turns = new ArrayList<>();
        for (AiChatMessage m : recent) {
            String role = "assistant".equalsIgnoreCase(m.getRole()) ? "model" : "user";
            if (turns.isEmpty() && "model".equals(role)) continue; // Gemini conversations must start with the user
            turns.add(new Turn(role, truncate(m.getContent(), 4000)));
        }
        if (turns.isEmpty()) turns.add(new Turn("user", "Hi"));
        return turns;
    }

    private String routesList() {
        return ROUTES.entrySet().stream().map(e -> e.getKey() + " - " + e.getValue()).collect(Collectors.joining("\n"));
    }

    private static Map<String, Object> obj(Map<String, Object> properties, List<String> required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "object");
        m.put("properties", properties);
        m.put("required", required);
        return m;
    }

    private static Map<String, Object> str(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static <T, R> List<R> list(List<T> items, int max, Function<T, R> f) {
        if (items == null) return List.of();
        return items.stream().filter(Objects::nonNull).limit(max).map(f).toList();
    }

    private static List<String> top(Map<String, Long> breakdown) {
        if (breakdown == null) return List.of();
        return breakdown.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5).map(e -> e.getKey() + " (" + e.getValue() + ")").toList();
    }

    /** HTML -> plain text (whitespace-normalised), capped. */
    private static String toPlain(String html, int max) {
        if (html == null) return "";
        String text = Jsoup.parse(html).text().trim();
        return truncate(text, max);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max).trim() + "…";
    }

    private static String stripFences(String text) {
        String t = text.trim();
        if (t.startsWith("```")) {
            t = t.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```\\s*$", "");
        }
        return t.trim();
    }

    /** Sanitises model HTML for the rich text editor; wraps bare text into paragraphs. */
    private static String cleanRich(String html) {
        if (html == null) return null;
        String t = stripFences(html);
        if (!t.contains("<")) {
            t = Arrays.stream(t.split("\\n\\s*\\n")).map(String::trim).filter(s -> !s.isBlank())
                    .map(s -> "<p>" + s.replace("\n", "<br>") + "</p>").collect(Collectors.joining());
        }
        return Jsoup.clean(t, RICH).trim();
    }
}
