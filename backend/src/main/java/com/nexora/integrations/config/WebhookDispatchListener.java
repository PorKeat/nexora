package com.nexora.integrations.config;

import com.nexora.integrations.event.WebhookEnqueuedEvent;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class WebhookDispatchListener {

    private final WebhookDeliveryWorker worker;

    public WebhookDispatchListener(WebhookDeliveryWorker worker) {
        this.worker = worker;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWebhookEnqueued(WebhookEnqueuedEvent event) {
        for (var deliveryId : event.deliveryIds()) {
            worker.deliver(deliveryId);
        }
    }
}
