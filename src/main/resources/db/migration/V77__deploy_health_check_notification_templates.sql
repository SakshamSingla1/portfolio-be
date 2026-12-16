-- Post-deploy health check emails (see DeploymentReadyNotifier).
--
-- 1) BACKEND-DEPLOYED (the "all good" email from V72) gains three rows in its details table:
--    API health, Service URL, and the commit/branch now filled from Render's RENDER_GIT_* vars.
-- 2) New BACKEND-DEPLOY-UNHEALTHY template: same layout, re-themed red, sent when the app
--    started but its own /api/v1/health call or the database check did not pass.
--
-- Both are done with REPLACE() on the V72 markup. If BACKEND-DEPLOYED was hand-edited in the
-- admin UI since then, the REPLACE calls simply match nothing and leave it unchanged.

-- ── 1) Success template: add health + URL rows, sharper subject ─────────────────────────
UPDATE notification_templates
SET subject = '✅ Backend deployed & API healthy ({{environment}}) — PortfoliosBuilder',
    message_body = REPLACE(
        REPLACE(
            message_body,
            '{{deployedAt}}</td></tr></table>',
            '{{deployedAt}}</td></tr>'
            || '<tr><td style="padding:4px 0;color:#6b7280;font-size:13px;font-weight:600">API health</td><td align="right" style="padding:4px 0;color:#047857;font-size:13px;font-weight:700">Passed</td></tr>'
            || '<tr><td style="padding:4px 0;color:#6b7280;font-size:13px;font-weight:600">Service URL</td><td align="right" style="padding:4px 0;color:#111827;font-size:13px;font-weight:700">{{serviceUrl}}</td></tr>'
            || '</table>'
        ),
        'this is just a heads up that the deploy went through cleanly.</p>',
        'this is just a heads up that the deploy went through cleanly.</p><p style="color:#4338ca;font-size:12px;margin:8px 0 0;line-height:1.6">Checks: {{healthSummary}}</p>'
    )
WHERE template = 'BACKEND-DEPLOYED';

INSERT INTO notification_template_variables (variable_name, html_content, template_id)
SELECT 'healthSummary', '{{healthSummary}}', id FROM notification_templates WHERE template = 'BACKEND-DEPLOYED';
INSERT INTO notification_template_variables (variable_name, html_content, template_id)
SELECT 'serviceUrl', '{{serviceUrl}}', id FROM notification_templates WHERE template = 'BACKEND-DEPLOYED';

-- ── 2) Failure template, derived from the (now updated) success one ─────────────────────
INSERT INTO notification_templates (template, subject, message_body, is_email, is_sms, is_whatsapp)
SELECT
    'BACKEND-DEPLOY-UNHEALTHY',
    '⚠️ Backend deployed but health check FAILED ({{environment}}) — PortfoliosBuilder',
    REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
        message_body,
        -- texts
        'The backend just deployed successfully to {{environment}}.', 'Health check failed after deploying to {{environment}}.'),
        'Backend Deployed Successfully</h1>', 'API Health Check Failed</h1>'),
        'A new build is live on {{environment}}.', 'A new build started on {{environment}} but is not answering correctly.'),
        'and is up and responding to requests.', 'and started, but the automatic post-deploy health check did not pass.'),
        'No action needed unless something looks off — this is just a heads up that the deploy went through cleanly.', 'Please check the Render logs for this deploy. The service may be serving errors or unable to reach the database.'),
        '>Passed</td>', '>Failed</td>'),
        'color:#047857;font-size:13px;font-weight:700">Failed', 'color:#b91c1c;font-size:13px;font-weight:700">Failed'),
        '&#128640;', '&#9888;&#65039;'),
        -- colors: indigo → red
        '#4338ca', '#b91c1c'),
        '#4f46e5', '#dc2626'),
        '#c7d2fe', '#fecaca'),
        '#e0e7ff', '#fee2e2'),
        '#a5b4fc', '#fca5a5'),
        '#eef2ff', '#fef2f2'),
        '#3730a3', '#991b1b'),
    1, 0, 0
FROM notification_templates
WHERE template = 'BACKEND-DEPLOYED';

INSERT INTO notification_template_variables (variable_name, html_content, template_id)
SELECT v.name, '{{' || v.name || '}}', t.id
FROM notification_templates t
CROSS JOIN (VALUES ('adminName'), ('environment'), ('version'), ('deployedAt'), ('healthSummary'), ('serviceUrl')) AS v(name)
WHERE t.template = 'BACKEND-DEPLOY-UNHEALTHY';
