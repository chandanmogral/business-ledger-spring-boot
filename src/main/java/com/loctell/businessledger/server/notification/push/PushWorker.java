package com.loctell.businessledger.server.notification.push;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Runs {@link PushOutboxProcessor}: right after a push is queued and committed (on a background thread, so the
 * request that caused it does not wait for Firebase), and on a short poll that picks up retries and anything missed.
 * Several workers or instances can run at once: claiming uses {@code SKIP LOCKED}.
 */
@Component
public class PushWorker {

    static final int BATCH = 50;

    private static final Logger log = LoggerFactory.getLogger(PushWorker.class);

    private final PushOutboxProcessor processor;
    private final PushProperties properties;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "push-dispatch");
        thread.setDaemon(true);
        return thread;
    });

    public PushWorker(PushOutboxProcessor processor, PushProperties properties) {
        this.processor = processor;
        this.properties = properties;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPushQueued(PushQueue.PushQueuedEvent event) {
        if (!properties.autoDispatchAfterCommit()) {
            return;
        }
        try {
            executor.execute(this::run);
        } catch (RejectedExecutionException e) {
            // Shutting down: the poll on the next start sends it.
        }
    }

    @Scheduled(
            fixedDelayString = "${business-ledger.notifications.push.poll-interval-ms:5000}",
            initialDelayString = "${business-ledger.notifications.push.poll-interval-ms:5000}")
    public void poll() {
        run();
    }

    private void run() {
        try {
            processor.processPending(BATCH);
        } catch (RuntimeException e) {
            log.warn("Push dispatch failed; it will be retried", e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }
}
