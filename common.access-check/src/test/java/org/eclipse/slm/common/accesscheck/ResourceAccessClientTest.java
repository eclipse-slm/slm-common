package org.eclipse.slm.common.accesscheck;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.twice;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ResourceAccessClientTest {

    private static final String URL = "http://resource-management:9010/resources/access-checks";

    private final UUID mine = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final UUID foreign = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-09T12:00:00Z"));

    private final Clock clock = new Clock() {
        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    private final RestClient.Builder builder = RestClient.builder();

    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    private final ResourceAccessClient client =
            new ResourceAccessClient(builder, "http://resource-management:9010/", Duration.ofSeconds(30), 100, clock);

    private String answer(UUID... readable) {
        var ids = java.util.Arrays.stream(readable).map(id -> "\"" + id + "\"").toList();
        return "{\"readable\":[" + String.join(",", ids) + "]}";
    }

    @Test
    void asksWithTheCallersTokenAndCachesTheAnswerPerTokenAndResource() {
        server.expect(once(), requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer token-a"))
                .andExpect(content().json("{\"resourceIds\":[\"" + mine + "\",\"" + foreign + "\"]}"))
                .andRespond(withSuccess(answer(mine), MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo(URL)).andExpect(header("Authorization", "Bearer token-b"))
                .andRespond(withSuccess(answer(), MediaType.APPLICATION_JSON));

        assertThat(client.readable("token-a", List.of(mine, foreign))).containsExactly(mine);
        // cached: no second request for token a, also not for a single resource
        assertThat(client.mayRead("token-a", mine)).isTrue();
        assertThat(client.mayRead("token-a", foreign)).isFalse();
        // never mixed between tokens
        assertThat(client.mayRead("token-b", mine)).isFalse();
        server.verify();
    }

    @Test
    void asksAgainAfterTheTtl() {
        server.expect(twice(), requestTo(URL)).andRespond(withSuccess(answer(mine), MediaType.APPLICATION_JSON));

        assertThat(client.mayRead("token", mine)).isTrue();
        now.set(now.get().plusSeconds(31));
        assertThat(client.mayRead("token", mine)).isTrue();
        server.verify();
    }

    @Test
    void failsClosedAndDoesNotCacheFailures() {
        server.expect(once(), requestTo(URL)).andRespond(withServerError());
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(answer(mine), MediaType.APPLICATION_JSON));

        assertThat(client.mayRead("token", mine)).isFalse();
        assertThat(client.mayRead("token", mine)).isTrue();
        server.verify();
    }

    @Test
    void withoutTokenNothingIsReadableAndNothingIsAsked() {
        assertThat(client.readable(null, List.of(mine))).isEmpty();
        assertThat(client.readable(" ", List.of(mine))).isEmpty();
        server.verify();
    }

    @Test
    void filtersItemsInOrderWithOneRequest() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(answer(mine), MediaType.APPLICATION_JSON));

        var items = List.of("PlatformResources-" + foreign, "other", "PlatformResources-" + mine);
        var filtered = client.filterReadable("token", items, item -> item.startsWith("PlatformResources-")
                ? Optional.of(UUID.fromString(item.substring("PlatformResources-".length()))) : Optional.empty());

        assertThat(filtered).containsExactly("PlatformResources-" + mine);
        server.verify();
    }

    @Test
    void splitsLargeRequestsAndBoundsTheCache() {
        var ids = new java.util.ArrayList<UUID>();
        for (int i = 0; i < ResourceAccessClient.MAX_IDS_PER_REQUEST + 1; i++) {
            ids.add(UUID.randomUUID());
        }
        server.expect(twice(), requestTo(URL)).andRespond(withSuccess(answer(), MediaType.APPLICATION_JSON));

        assertThat(client.readable("token", ids)).isEmpty();
        assertThat(client.cachedAnswers()).isLessThanOrEqualTo(ResourceAccessClient.MAX_IDS_PER_REQUEST);
        server.verify();
    }
}
