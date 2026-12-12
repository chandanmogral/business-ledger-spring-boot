package com.loctell.businessledger.server.notification.push;

import java.util.Map;

/**
 * One push to one device. {@code data} travels with it so the app can open the right screen; it never holds tokens
 * or secrets.
 */
public record PushMessage(String token, String title, String body, Map<String, String> data) {}
