package com.nexora.integrations.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public final class WebhookRequests {

    private WebhookRequests() {
    }

    public record CreateWebhookRequest(
            @NotNull UUID organizationId,
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Size(max = 1000) String url,
            @NotEmpty @Size(max = 4) List<String> events
    ) {
    }

    public record UpdateWebhookRequest(
            @Size(max = 100) String name,
            @Size(max = 1000) String url,
            @Size(max = 4) List<String> events,
            Boolean enabled
    ) {
    }
}
