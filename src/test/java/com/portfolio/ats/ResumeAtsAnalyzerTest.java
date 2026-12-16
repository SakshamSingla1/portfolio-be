package com.portfolio.ats;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResumeAtsAnalyzerTest {

    static final String STRONG = String.join("\n",
            "AARAV SHARMA",
            "Senior Software Engineer",
            "Bengaluru, India | +91 98765 43210 | aarav.sharma@example.com | linkedin.com/in/aaravsharma",
            "SUMMARY",
            "Backend engineer with 6 years building payments infrastructure in Java and Spring Boot.",
            "EXPERIENCE",
            "Razorpay — Senior Software Engineer Apr 2023 – Present",
            "• Led the payouts platform rewrite in Spring Boot and Kafka, cutting payout latency by 40%.",
            "• Designed an idempotent ledger service on PostgreSQL handling 2M transactions a day.",
            "• Mentored 4 engineers and introduced code review guidelines that reduced incidents by 30%.",
            "• Automated canary deployments with GitHub Actions and Kubernetes, shipping 3x more releases.",
            "Infosys — Software Engineer II Jul 2020 – Mar 2023",
            "• Built REST APIs for a banking client serving 500,000 customers using Java 11 and Hibernate.",
            "• Migrated 12 services from on-prem to AWS, saving ₹40 lakh a year in hosting.",
            "EDUCATION",
            "B.Tech, Computer Science — VIT Vellore 2016 – 2020",
            "SKILLS",
            "Java, Spring Boot, Kafka, PostgreSQL, Redis, Docker, Kubernetes, AWS, Microservices, CI/CD, Git, React");

    static final String WEAK = String.join("\n",
            "Rahul Verma", "rahul.v@example.com", "About me",
            "I am a hard working developer. I am responsible for many things in my company.",
            "Work History",
            "I worked on the website and helped with the backend. I was responsible for fixing bugs etc.",
            "Education", "BSc IT 2019", "Technologies", "HTML, CSS, JavaScript, PHP");

    static final String JD = String.join("\n",
            "Senior Backend Engineer – Payments",
            "Build and scale our payments platform. Design distributed systems and mentor engineers.",
            "- 5+ years with Java or Kotlin and Spring Boot",
            "- PostgreSQL, Redis and Kafka; Kubernetes, Docker and AWS",
            "- Payment reconciliation pipelines; gRPC; Terraform. Payments reconciliation is a plus.");

    private static AtsReport run(String text, String jd, double columns) {
        return ResumeAtsAnalyzer.analyze(new ResumeDocument(text, 1, columns), jd);
    }

    @Test
    void strongResumeScoresHighAndWeakResumeLow() {
        AtsReport strong = run(STRONG, null, 0.02);
        AtsReport weak = run(WEAK, null, 0.02);
        assertTrue(strong.score() >= 85, "strong: " + strong.score());
        assertTrue(weak.score() < 60, "weak: " + weak.score());
        assertFalse(weak.topFixes().isEmpty());
    }

    @Test
    void sameInputGivesSameScore() {
        assertEquals(run(STRONG, JD, 0.02).score(), run(STRONG, JD, 0.02).score());
    }

    @Test
    void jobDescriptionKeywordsAreMatchedAndMissingOnesReported() {
        AtsReport r = run(STRONG, JD, 0.02);
        assertTrue(r.jobMatched());
        assertTrue(r.keywords().matched().contains("Kafka"));
        assertTrue(r.keywords().missing().contains("Kotlin"));
        assertTrue(r.keywords().missing().contains("gRPC"));
    }

    @Test
    void twoColumnLayoutIsPenalised() {
        int single = run(STRONG, null, 0.02).score();
        int twoCol = run(STRONG, null, 0.45).score();
        assertTrue(twoCol < single);
    }

    @Test
    void emailDomainIsNotMistakenForAWebsite() {
        AtsReport r = run(WEAK, null, 0.02);
        AtsReport.Check links = r.categories().stream().filter(c -> c.key().equals("contact")).findFirst().orElseThrow()
                .checks().stream().filter(c -> c.key().equals("links")).findFirst().orElseThrow();
        assertEquals(AtsReport.Status.FAIL, links.status());
    }

    @Test
    void scannedPdfFailsReadability() {
        AtsReport r = ResumeAtsAnalyzer.analyze(new ResumeDocument("Rahul", 2, 0), null);
        assertTrue(r.score() < 40, "scan: " + r.score());
        assertEquals("Readable text", r.topFixes().get(0).label());
    }
}
