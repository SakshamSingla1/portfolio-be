package com.portfolio.servicesImpl;

import com.portfolio.dtos.Deployment.DeploymentNotificationRequestDTO;
import com.portfolio.services.DeploymentNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.CompositeHealth;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Emails every ACTIVE SUPER_ADMIN once a freshly deployed backend has started AND passed a
 * post-deploy health check, so a push to Render ends with "API is working fine" in your inbox
 * (or a red "health check failed" email if it isn't).
 * <p>
 * When it runs: under the "prod" profile, or whenever the process runs on Render (Render sets
 * {@code RENDER=true} on every service), so a missing SPRING_PROFILES_ACTIVE on Render no longer
 * silently disables it. Local {@code mvn spring-boot:run} (dev profile, no RENDER) never fires.
 * <p>
 * What "healthy" means, checked on a background thread so startup is never delayed:
 * <ol>
 *   <li>a real HTTP GET to this instance's own public {@code /api/v1/health} returns 200 "OK"
 *       (proves the web server, security filter chain and routing are serving requests), and</li>
 *   <li>Spring Boot Actuator reports the database ("db") component as UP.</li>
 * </ol>
 * Other actuator components (e.g. the Gmail SMTP "mail" indicator, unused now that mail goes
 * through Resend) are listed in the email for information but do not fail the check.
 * The check retries a few times before declaring failure, to ride out a slow connection pool.
 * <p>
 * Version info comes from Render automatically: {@code RENDER_GIT_COMMIT} / {@code RENDER_GIT_BRANCH}
 * (APP_VERSION still wins if you set it explicitly).
 * <p>
 * Known limitation (unchanged): a crash-looping instance re-sends on every restart.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeploymentReadyNotifier {

    private static final int MAX_ATTEMPTS = 6;
    private static final Duration RETRY_DELAY = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final DeploymentNotificationService deploymentNotificationService;
    private final HealthEndpoint healthEndpoint;
    private final Environment environment;

    @Value("${app.version:unspecified}")
    private String appVersion;

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        boolean prodProfile = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        boolean onRender = "true".equalsIgnoreCase(System.getenv("RENDER"));
        if (!prodProfile && !onRender) {
            return;
        }

        int port = environment.getProperty("local.server.port", Integer.class,
                environment.getProperty("server.port", Integer.class, 8080));

        Thread worker = new Thread(() -> checkHealthAndNotify(port), "deploy-health-notifier");
        worker.setDaemon(true);
        worker.start();
    }

    private void checkHealthAndNotify(int port) {
        HealthResult result = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            result = runHealthCheck(port);
            if (result.healthy()) {
                break;
            }
            log.warn("Post-deploy health check attempt {}/{} failed: {}", attempt, MAX_ATTEMPTS, result.summary());
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(RETRY_DELAY.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }

        try {
            deploymentNotificationService.notifySuperAdminsOfDeployment(
                    DeploymentNotificationRequestDTO.builder()
                            .environment(resolveEnvironmentLabel())
                            .version(resolveVersion())
                            .healthy(result.healthy())
                            .healthSummary(result.summary())
                            .serviceUrl(env("RENDER_EXTERNAL_URL", "—"))
                            .build()
            );
        } catch (Exception e) {
            // Never let a notification failure affect the already-started application.
            log.warn("Failed to send automatic backend-deployed notification: {}", e.getMessage());
        }
    }

    private HealthResult runHealthCheck(int port) {
        // 1) End-to-end HTTP request against this instance's own public health endpoint.
        String apiStatus;
        boolean apiOk;
        try {
            HttpClient client = HttpClient.newBuilder().connectTimeout(REQUEST_TIMEOUT).build();
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/health"))
                    .timeout(REQUEST_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            apiOk = response.statusCode() == 200 && "OK".equalsIgnoreCase(response.body().trim());
            apiStatus = apiOk ? "API responding (200 OK)" : "API returned HTTP " + response.statusCode();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new HealthResult(false, "Health check interrupted");
        } catch (Exception e) {
            apiOk = false;
            apiStatus = "API unreachable (" + e.getClass().getSimpleName() + ")";
        }

        // 2) Actuator components; only "db" is treated as critical.
        boolean dbOk = true;
        String components;
        try {
            HealthComponent health = healthEndpoint.health();
            if (health instanceof CompositeHealth composite) {
                Map<String, HealthComponent> parts = composite.getComponents();
                if (parts.containsKey("db")) {
                    dbOk = Status.UP.equals(parts.get("db").getStatus());
                }
                components = parts.entrySet().stream()
                        .map(e -> e.getKey() + " " + e.getValue().getStatus().getCode())
                        .collect(Collectors.joining(", "));
            } else {
                components = "overall " + health.getStatus().getCode();
            }
        } catch (Exception e) {
            dbOk = false;
            components = "actuator health unavailable (" + e.getClass().getSimpleName() + ")";
        }

        String summary = apiStatus + " · Database " + (dbOk ? "UP" : "DOWN") + " · " + components;
        return new HealthResult(apiOk && dbOk, summary);
    }

    private String resolveVersion() {
        if (appVersion != null && !appVersion.isBlank() && !"unspecified".equalsIgnoreCase(appVersion)) {
            return appVersion;
        }
        String commit = System.getenv("RENDER_GIT_COMMIT");
        if (commit == null || commit.isBlank()) {
            return "unspecified";
        }
        String shortSha = commit.length() > 7 ? commit.substring(0, 7) : commit;
        String branch = System.getenv("RENDER_GIT_BRANCH");
        return branch == null || branch.isBlank() ? shortSha : shortSha + " on " + branch;
    }

    private String resolveEnvironmentLabel() {
        String service = System.getenv("RENDER_SERVICE_NAME");
        return service == null || service.isBlank() ? "production" : "production (" + service + ")";
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private record HealthResult(boolean healthy, String summary) {
    }
}
