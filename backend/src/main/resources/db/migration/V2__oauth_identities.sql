CREATE TABLE oauth_identities (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL,
    provider_subject VARCHAR(255) NOT NULL,
    email VARCHAR(320) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT oauth_identities_provider_ck CHECK (provider IN ('google','github')),
    CONSTRAINT oauth_identities_provider_subject_uq UNIQUE (provider, provider_subject)
);
CREATE INDEX oauth_identities_user_idx ON oauth_identities (user_id);
