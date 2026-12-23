package org.eclipse.slm.common.restclient.feign;

import feign.Request;
import feign.Response;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeignResponseExceptionTest {

    @Test
    void describesTheRequestWithoutBodyQueryAndCredentials() {
        Map<String, Collection<String>> headers = Map.of("X-Token", List.of("header-value"),
                "Authorization", List.of("Bearer header-value"), "content-type", List.of("application/json"));
        var request = Request.create(Request.HttpMethod.POST, "https://host/path?key=query-value", headers,
                "body-value".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8, null);
        var response = Response.builder().status(500).request(request).headers(Map.of()).build();

        var exception = new FeignResponseException("Client#method", response, "response-body");

        assertTrue(exception.getMessage().contains("POST https://host/path"));
        assertTrue(exception.getMessage().contains("response-body"));
        for (var value : List.of("header-value", "query-value", "body-value")) {
            assertFalse(exception.getMessage().contains(value));
        }
        assertEquals("https://host/path", exception.getRequestUrl());
        assertEquals(1, exception.getRequestHeaders().size());
        assertEquals(List.of("application/json"), exception.getRequestHeaders().get("Content-Type"));
    }
}
