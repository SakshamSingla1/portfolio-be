-- Two new portfolio templates (portfolio-main: BentoTemplate / NoirTemplate).
-- Same pattern as V66: widen the CHECK constraint on profiles.template_key.
ALTER TABLE profiles
    DROP CONSTRAINT IF EXISTS profiles_template_key_check;

ALTER TABLE profiles
    ADD CONSTRAINT profiles_template_key_check
    CHECK (template_key IN ('CLASSIC', 'MODERN', 'MINIMAL', 'BOLD', 'TERMINAL', 'ELEGANT', 'CREATIVE', 'BENTO', 'NOIR'));
