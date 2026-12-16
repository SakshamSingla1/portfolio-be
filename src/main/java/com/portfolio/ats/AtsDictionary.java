package com.portfolio.ats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vocabulary used by {@link ResumeAtsAnalyzer}. Kept separate so it can grow without touching
 * the scoring logic. Every list is lowercase; skill variants are matched on word boundaries
 * against normalised text (see {@link ResumeAtsAnalyzer#normalise(String)}).
 */
final class AtsDictionary {

    private AtsDictionary() {
    }

    /** Like Set.of but tolerant of duplicates, so the lists can be edited freely. */
    private static Set<String> set(String... items) {
        return Set.copyOf(java.util.Arrays.asList(items));
    }

    /** canonical skill name -> variants that count as the same skill (canonical name included). */
    static final Map<String, List<String>> SKILLS = new LinkedHashMap<>();

    private static void skill(String canonical, String... variants) {
        List<String> all = new java.util.ArrayList<>();
        all.add(canonical.toLowerCase());
        for (String v : variants) all.add(v.toLowerCase());
        SKILLS.put(canonical, all);
    }

    static {
        // ── languages
        skill("Java");
        skill("JavaScript", "js", "es6", "ecmascript");
        skill("TypeScript");
        skill("Python");
        skill("Go (Golang)", "golang");
        skill("Rust");
        skill("C++", "cpp");
        skill("C#", "csharp");
        skill("Kotlin");
        skill("Swift");
        skill("Ruby");
        skill("PHP");
        skill("Scala");
        skill("R programming", "r language");
        skill("SQL");
        skill("Bash", "shell scripting", "shell");
        skill("HTML", "html5");
        skill("CSS", "css3");
        skill("Dart");
        // ── frontend / mobile
        skill("React", "react.js", "reactjs");
        skill("Next.js", "nextjs");
        skill("Angular", "angularjs");
        skill("Vue", "vue.js", "vuejs");
        skill("Svelte");
        skill("Redux");
        skill("Tailwind CSS", "tailwind", "tailwindcss");
        skill("Material UI", "mui", "material-ui");
        skill("React Native");
        skill("Flutter");
        skill("Android");
        skill("iOS");
        skill("Webpack");
        skill("Vite");
        // ── backend / frameworks
        skill("Node.js", "nodejs", "node js", "node");
        skill("Express", "express.js", "expressjs");
        skill("NestJS", "nest.js");
        skill("Spring Boot", "springboot", "spring");
        skill("Hibernate", "jpa");
        skill("Django");
        skill("Flask");
        skill("FastAPI");
        skill(".NET", "dotnet", "asp.net");
        skill("Ruby on Rails", "rails");
        skill("Laravel");
        skill("GraphQL");
        skill("REST APIs", "rest api", "restful", "restful apis", "rest apis");
        skill("gRPC");
        skill("Microservices", "microservice", "micro-services");
        skill("Kafka", "apache kafka");
        skill("RabbitMQ");
        skill("WebSockets", "websocket");
        // ── data / storage
        skill("PostgreSQL", "postgres", "psql");
        skill("MySQL");
        skill("MongoDB", "mongo");
        skill("Redis");
        skill("Elasticsearch", "elastic search", "opensearch");
        skill("DynamoDB");
        skill("Cassandra");
        skill("Oracle");
        skill("SQL Server", "mssql");
        skill("Snowflake");
        skill("BigQuery");
        skill("Spark", "apache spark", "pyspark");
        skill("Hadoop");
        skill("Airflow", "apache airflow");
        skill("dbt");
        skill("ETL", "elt", "data pipelines", "data pipeline");
        skill("Data warehousing", "data warehouse");
        skill("Pandas");
        skill("NumPy");
        skill("Tableau");
        skill("Power BI", "powerbi");
        skill("Excel", "microsoft excel", "ms excel");
        // ── AI / ML
        skill("Machine Learning", "ml");
        skill("Deep Learning");
        skill("NLP", "natural language processing");
        skill("Computer Vision");
        skill("TensorFlow");
        skill("PyTorch");
        skill("scikit-learn", "sklearn");
        skill("LLMs", "llm", "large language models", "generative ai", "genai");
        skill("Prompt engineering");
        skill("RAG", "retrieval augmented generation", "retrieval-augmented generation");
        // ── cloud / devops
        skill("AWS", "amazon web services");
        skill("GCP", "google cloud", "google cloud platform");
        skill("Azure", "microsoft azure");
        skill("Docker", "containers", "containerization");
        skill("Kubernetes", "k8s");
        skill("Terraform");
        skill("Ansible");
        skill("CI/CD", "cicd", "ci cd", "continuous integration", "continuous delivery", "continuous deployment");
        skill("Jenkins");
        skill("GitHub Actions");
        skill("GitLab CI", "gitlab");
        skill("Git", "github", "version control");
        skill("Linux", "unix");
        skill("Nginx");
        skill("Serverless", "lambda", "aws lambda");
        skill("Monitoring", "observability", "prometheus", "grafana", "datadog");
        // ── engineering practice
        skill("System design", "distributed systems", "scalability");
        skill("Data structures", "algorithms", "dsa");
        skill("OOP", "object-oriented programming", "object oriented programming", "object-oriented design");
        skill("Design patterns");
        skill("Automated testing", "unit testing", "integration testing", "test automation", "automated tests", "unit tests", "tdd", "test-driven development", "junit", "jest", "pytest");
        skill("Security", "owasp", "authentication", "oauth", "jwt");
        skill("Performance optimization", "performance tuning");
        skill("Agile", "scrum", "kanban", "sprint");
        skill("Jira");
        // ── design / product / business
        skill("Figma");
        skill("UI/UX", "ux", "ui design", "user experience", "user interface");
        skill("Product management", "product roadmap", "roadmapping");
        skill("Stakeholder management", "stakeholders");
        skill("Project management", "pmp");
        skill("Data analysis", "data analytics", "analytics");
        skill("A/B testing", "ab testing", "experimentation");
        skill("SEO", "search engine optimization");
        skill("Digital marketing", "performance marketing");
        skill("Salesforce", "crm");
        skill("Financial modeling", "financial modelling");
        // ── people skills (only count when written out)
        skill("Leadership", "led a team", "team lead", "tech lead");
        skill("Mentoring", "mentored", "mentorship", "coaching");
        skill("Communication", "communication skills");
        skill("Collaboration", "cross-functional", "cross functional");
        skill("Problem solving", "problem-solving");
    }

    /** Section heading synonyms. A short line matching one of these starts that section. */
    static final Map<String, List<String>> SECTIONS = new LinkedHashMap<>();

    static {
        SECTIONS.put("experience", List.of("experience", "work experience", "professional experience", "employment",
                "employment history", "work history", "career history", "internships", "internship",
                "relevant experience", "experience summary"));
        SECTIONS.put("education", List.of("education", "academic background", "academics", "qualifications",
                "educational qualifications", "education and training", "academic qualifications"));
        SECTIONS.put("skills", List.of("skills", "technical skills", "core skills", "key skills", "core competencies",
                "competencies", "technologies", "tech stack", "tools", "skills and tools", "areas of expertise", "expertise"));
        SECTIONS.put("summary", List.of("summary", "professional summary", "profile", "professional profile", "about",
                "about me", "objective", "career objective", "career summary"));
        SECTIONS.put("projects", List.of("projects", "personal projects", "key projects", "academic projects",
                "selected projects", "side projects", "open source"));
        SECTIONS.put("certifications", List.of("certifications", "certification", "certificates", "licenses",
                "achievements", "awards", "honors", "honours", "accomplishments", "awards and achievements"));
    }

    /** Strong verbs a bullet should start with (base and past forms). */
    static final Set<String> ACTION_VERBS = set(
            "achieved", "accelerated", "added", "analysed", "analyzed", "architected", "automated", "boosted", "built",
            "championed", "collaborated", "completed", "configured", "consolidated", "contributed", "converted",
            "coordinated", "created", "cut", "debugged", "decreased", "defined", "delivered", "deployed", "designed",
            "developed", "devised", "diagnosed", "directed", "doubled", "drove", "eliminated", "enabled", "engineered",
            "enhanced", "established", "evaluated", "expanded", "facilitated", "fixed", "generated", "grew", "guided",
            "halved", "headed", "identified", "implemented", "improved", "increased", "initiated", "innovated",
            "installed", "integrated", "introduced", "launched", "led", "maintained", "managed", "maximized",
            "mentored", "migrated", "minimized", "modernized", "monitored", "negotiated", "optimized", "optimised",
            "orchestrated", "organized", "overhauled", "owned", "partnered", "pioneered", "planned", "presented",
            "prioritized", "produced", "programmed", "prototyped", "published", "raised", "rebuilt", "redesigned",
            "reduced", "refactored", "replaced", "resolved", "restructured", "revamped", "saved", "scaled",
            "secured", "shipped", "simplified", "spearheaded", "standardized", "streamlined", "strengthened",
            "supervised", "supported", "taught", "tested", "trained", "transformed", "tripled", "troubleshot",
            "unified", "upgraded", "won", "wrote", "ran", "sold", "founded", "hired", "onboarded", "coached",
            "authored", "closed", "conducted", "earned", "exceeded", "forecasted", "handled", "hosted", "lowered",
            "measured", "modeled", "operated", "pitched", "recruited", "researched", "scoped", "shaped", "sourced",
            // present-tense forms for a current role
            "achieve", "analyse", "analyze", "architect", "automate", "build", "collaborate", "coordinate", "create",
            "deliver", "deploy", "design", "develop", "drive", "engineer", "enhance", "implement", "improve", "lead",
            "maintain", "manage", "mentor", "migrate", "optimize", "optimise", "own", "plan", "reduce", "scale",
            "ship", "streamline", "support", "test", "write");

    /** Phrases that describe duties instead of results. */
    static final List<String> WEAK_PHRASES = List.of(
            "responsible for", "worked on", "helped with", "helped to", "assisted in", "assisted with",
            "duties included", "duties include", "involved in", "tasked with", "in charge of", "participated in",
            "various tasks", "etc");

    static final Set<String> STOPWORDS = set(
            "a", "about", "above", "across", "after", "all", "also", "am", "an", "and", "any", "are", "as", "at", "be",
            "been", "being", "both", "but", "by", "can", "could", "did", "do", "does", "doing", "each", "either", "for",
            "from", "further", "had", "has", "have", "having", "he", "her", "here", "his", "how", "i", "if", "in",
            "into", "is", "it", "its", "just", "may", "me", "might", "more", "most", "must", "my", "no", "nor", "not",
            "of", "on", "once", "one", "only", "or", "other", "our", "out", "over", "own", "per", "same", "shall",
            "she", "should", "so", "some", "such", "than", "that", "the", "their", "them", "then", "there", "these",
            "they", "this", "those", "through", "to", "too", "under", "until", "up", "upon", "us", "very", "via",
            "was", "we", "well", "were", "what", "when", "where", "which", "while", "who", "whom", "why", "will",
            "with", "within", "without", "would", "you", "your", "yours");

    /** Words common in any job ad that say nothing about the role's actual requirements. */
    static final Set<String> JOB_AD_FILLER = set(
            "ability", "able", "apply", "applicants", "applicant", "benefits", "best", "candidate", "candidates",
            "company", "competitive", "culture", "day", "degree", "environment", "equal", "excellent", "experience",
            "experienced", "familiarity", "fast", "good", "great", "help", "highly", "including", "join", "knowledge",
            "like", "looking", "make", "minimum", "new", "nice", "office", "opportunity", "plus", "position",
            "preferred", "proficiency", "proficient", "qualifications", "related", "remote", "required", "requirements",
            "responsibilities", "role", "salary", "skills", "solid", "strong", "team", "teams", "understanding",
            "using", "want", "way", "work", "working", "world", "year", "years", "we're", "you'll", "job", "jobs",
            "hire", "hiring", "based", "level", "etc", "e.g", "i.e", "time", "full", "part", "eg", "ie", "across",
            "build", "building", "use", "used", "within", "ensure", "across", "own", "high", "quality", "across",
            "growth", "grow", "opportunities", "people", "product", "products", "business", "customers", "customer",
            "end", "nice", "have", "looking", "description", "summary", "about", "us", "ideal", "bonus", "must",
            "process", "processes", "services", "service", "system", "systems", "platform", "engineer", "engineers",
            "senior", "junior", "lead", "manager", "develop", "design", "write", "deliver", "support", "million", "millions");
}
