package com.loctell.businessledger.server.shared.json;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.math.BigInteger;

/**
 * Accepts JSON integer or decimal-string tokens for {@code long} paise without floating-point conversion.
 */
public class ExactLongPaiseDeserializer extends JsonDeserializer<Long> {

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext ctxt) throws IOException {
        return switch (parser.currentToken()) {
            case VALUE_STRING -> parsePaiseString(parser.getText());
            case VALUE_NUMBER_INT -> {
                long value = parser.getLongValue();
                String canonical = Long.toString(value);
                if (!canonical.equals(parser.getText().trim())) {
                    throw ctxt.weirdStringException(parser.getText(), Long.class, "Paise integer is out of long range");
                }
                yield value;
            }
            default -> throw ctxt.wrongTokenException(parser, Long.class, parser.currentToken(), "Expected paise integer");
        };
    }

    static long parsePaiseString(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Paise is required");
        }
        String trimmed = text.trim();
        if (!trimmed.matches("-?\\d+")) {
            throw new IllegalArgumentException("Paise must be a decimal integer");
        }
        BigInteger bi = new BigInteger(trimmed);
        if (bi.compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || bi.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            throw new IllegalArgumentException("Paise is out of supported long range");
        }
        return bi.longValue();
    }
}