package com.loctell.businessledger.server.notification.push;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local and test stand-in for Firebase: keeps what would have been sent. A token can be told to answer with a given
 * result, to exercise invalid tokens and retries.
 */
public class RecordingPushDeliveryGateway implements PushDeliveryGateway {

    private final List<PushMessage> sent = new ArrayList<>();
    private final Map<String, PushResult> scripted = new ConcurrentHashMap<>();

    @Override
    public boolean isConfigured() {
        return true;
    }

    @Override
    public synchronized PushResult send(PushMessage message) {
        PushResult result = scripted.getOrDefault(message.token(), PushResult.DELIVERED);
        if (result == PushResult.DELIVERED) {
            sent.add(message);
        }
        return result;
    }

    public synchronized List<PushMessage> sent() {
        return List.copyOf(sent);
    }

    /** Pushes to {@code token} answer with {@code result} until {@link #reset}. */
    public void answer(String token, PushResult result) {
        scripted.put(token, result);
    }

    public synchronized void reset() {
        sent.clear();
        scripted.clear();
    }
}
