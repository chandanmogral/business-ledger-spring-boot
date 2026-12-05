package com.loctell.businessledger.server.shared.json;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExactLongPaiseDeserializerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    record PaiseHolder(@JsonDeserialize(using = ExactLongPaiseDeserializer.class) Long amountPaise) {}

    @Test
    void acceptsDecimalStringPaise() throws Exception {
        assertThat(mapper.readValue("{\"amountPaise\":\"12345\"}", PaiseHolder.class).amountPaise()).isEqualTo(12345L);
    }

    @Test
    void acceptsJsonLongPaise() throws Exception {
        assertThat(mapper.readValue("{\"amountPaise\":99}", PaiseHolder.class).amountPaise()).isEqualTo(99L);
    }

    @Test
    void rejectsNonIntegerString() {
        assertThatThrownBy(() -> mapper.readValue("{\"amountPaise\":\"12.34\"}", PaiseHolder.class))
                .isInstanceOf(Exception.class);
    }

    @Test
    void parsePaiseStringRejectsBlank() {
        assertThatThrownBy(() -> ExactLongPaiseDeserializer.parsePaiseString("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}