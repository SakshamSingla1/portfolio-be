package com.portfolio.dtos.Deployment;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Optional context about the deploy, passed by whatever calls the notify-deployment endpoint
 * (a CI/CD pipeline step, or a SUPER_ADMIN triggering it manually). Every field is optional —
 * {@link com.portfolio.servicesImpl.DeploymentNotificationServiceImpl} fills in sensible
 * defaults for anything left blank.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentNotificationRequestDTO {
    private String environment;
    private String version;
    /** Result of the post-deploy health check; null means "not checked" (e.g. manual trigger). */
    private Boolean healthy;
    /** Human-readable health detail shown in the email. */
    private String healthSummary;
    /** Public URL of the deployed service (Render's RENDER_EXTERNAL_URL). */
    private String serviceUrl;
}
