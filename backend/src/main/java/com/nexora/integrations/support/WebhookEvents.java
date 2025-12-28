package com.nexora.integrations.support;

import java.util.List;
import java.util.Set;

public final class WebhookEvents {

    public static final String ENVIRONMENT_UPDATED = "environment.updated";
    public static final String SECRET_REVEALED = "secret.revealed";
    public static final String VARIABLES_IMPORTED = "variables.imported";
    public static final String WEBHOOK_TEST = "webhook.test";

    public static final List<String> SUBSCRIBABLE = List.of(ENVIRONMENT_UPDATED, SECRET_REVEALED, VARIABLES_IMPORTED);
    public static final Set<String> ALL = Set.of(ENVIRONMENT_UPDATED, SECRET_REVEALED, VARIABLES_IMPORTED, WEBHOOK_TEST);

    private WebhookEvents() {
    }
}
