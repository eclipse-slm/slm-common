package org.eclipse.slm.common.accesscheck;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asks the Resource Management which resources the caller may read ({@code POST /resources/access-checks}), with the
 * caller's own token. The answers are cached per token and resource for a short time, so that a page of submodels
 * costs at most one request and repeated reads none.
 * <p>
 * Fails closed: if the Resource Management cannot be asked, no resource is readable (the warning is logged at most
 * once a minute).
 */
public class ResourceAccessClient {

    /** Most ids per request to the Resource Management. */
    public static final int MAX_IDS_PER_REQUEST = 1000;

    private static final Logger LOG = LoggerFactory.getLogger(ResourceAccessClient.class);

    private static final Duration WARN_INTERVAL = Duration.ofMinutes(1);

    private final RestClient http;

    private final Duration ttl;

    private final int maxEntries;

    private final Clock clock;

    private final Map<Key, Entry> cache = new ConcurrentHashMap<>();

    private final AtomicLong lastWarning = new AtomicLong();

    public ResourceAccessClient(RestClient.Builder http, String resourceManagementUrl, Duration ttl, int maxEntries) {
        this(http, resourceManagementUrl, ttl, maxEntries, Clock.systemUTC());
    }

    ResourceAccessClient(RestClient.Builder http, String resourceManagementUrl, Duration ttl, int maxEntries,
                         Clock clock) {
        this.http = http.baseUrl(stripTrailingSlash(resourceManagementUrl)).build();
        this.ttl = ttl;
        this.maxEntries = maxEntries;
        this.clock = clock;
    }

    /** Whether the caller with this token may read the resource. */
    public boolean mayRead(String bearerToken, UUID resourceId) {
        return readable(bearerToken, List.of(resourceId)).contains(resourceId);
    }

    /**
     * The items the caller may read, in their order: one access check for all of them. Items without a resource
     * (the function returns empty) are left out, as are items of resources the caller may not read.
     */
    public <T> List<T> filterReadable(String bearerToken, Collection<T> items,
                                      java.util.function.Function<T, java.util.Optional<UUID>> resourceIdOf) {
        var ids = new LinkedHashSet<UUID>();
        for (var item : items) {
            resourceIdOf.apply(item).ifPresent(ids::add);
        }
        var readable = readable(bearerToken, ids);
        return items.stream()
                .filter(item -> resourceIdOf.apply(item).map(readable::contains).orElse(false))
                .toList();
    }

    /**
     * The resources among the given ones the caller with this token may read; empty without a token.
     */
    public Set<UUID> readable(String bearerToken, Collection<UUID> resourceIds) {
        if (bearerToken == null || bearerToken.isBlank() || resourceIds.isEmpty()) {
            return Set.of();
        }
        var tokenHash = hash(bearerToken);
        var now = clock.instant();
        var result = new HashSet<UUID>();
        var unknown = new LinkedHashSet<UUID>();
        for (var id : resourceIds) {
            var entry = cache.get(new Key(tokenHash, id));
            if (entry != null && entry.expiresAt().isAfter(now)) {
                if (entry.readable()) {
                    result.add(id);
                }
            } else {
                unknown.add(id);
            }
        }
        if (unknown.isEmpty()) {
            return result;
        }
        var ids = new ArrayList<>(unknown);
        for (int from = 0; from < ids.size(); from += MAX_IDS_PER_REQUEST) {
            var chunk = ids.subList(from, Math.min(ids.size(), from + MAX_IDS_PER_REQUEST));
            var readable = ask(bearerToken, chunk);
            if (readable == null) {
                continue; // fail closed, and do not cache the failure
            }
            makeRoom(chunk.size());
            var expiresAt = clock.instant().plus(ttl);
            for (var id : chunk) {
                var ok = readable.contains(id);
                cache.put(new Key(tokenHash, id), new Entry(ok, expiresAt));
                if (ok) {
                    result.add(id);
                }
            }
        }
        return result;
    }

    private Set<UUID> ask(String bearerToken, List<UUID> ids) {
        try {
            var response = http.post()
                    .uri("/resources/access-checks")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new Request(ids))
                    .retrieve()
                    .body(Response.class);
            return response == null || response.readable() == null ? Set.of() : Set.copyOf(response.readable());
        } catch (RestClientException e) {
            var now = clock.millis();
            var last = lastWarning.get();
            if (now - last >= WARN_INTERVAL.toMillis() && lastWarning.compareAndSet(last, now)) {
                LOG.warn("Access check at the Resource Management failed, treating {} resources as not readable: {}",
                        ids.size(), e.getMessage());
            }
            return null;
        }
    }

    private void makeRoom(int needed) {
        if (cache.size() + needed <= maxEntries) {
            return;
        }
        var now = clock.instant();
        cache.values().removeIf(entry -> !entry.expiresAt().isAfter(now));
        if (cache.size() + needed > maxEntries) {
            cache.clear();
        }
    }

    /** Number of cached answers (tests). */
    int cachedAnswers() {
        return cache.size();
    }

    private static String hash(String token) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private record Key(String tokenHash, UUID resourceId) {
    }

    private record Entry(boolean readable, Instant expiresAt) {
    }

    record Request(List<UUID> resourceIds) {
    }

    record Response(Set<UUID> readable) {
    }
}
