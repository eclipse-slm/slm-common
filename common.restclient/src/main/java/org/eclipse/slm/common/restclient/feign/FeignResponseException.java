package org.eclipse.slm.common.restclient.feign;

import feign.Response;


import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class FeignResponseException extends RuntimeException {

    /** The only request headers that are kept, see {@link #getRequestHeaders()}. */
    private static final Set<String> DESCRIBING_HEADERS = Set.of("Accept", "Content-Type", "Content-Length");

    private int statusCode;

    private String requestUrl;

    private String requestHttpMethod;

    private Map<String, Collection<String>> requestHeaders;

    private String body;


    public FeignResponseException(String methodKey, Response response, String body) {
        super(String.format("Error in method %s: Status %d, Body: %s, Request: %s %s", methodKey,
                response.status(), body, response.request().httpMethod(), withoutQuery(response.request().url())));
        this.statusCode = response.status();
        this.requestUrl = withoutQuery(response.request().url());
        this.requestHttpMethod = response.request().httpMethod().toString();
        this.requestHeaders = describingHeaders(response.request().headers());
        this.body = body;

    }

    /** Message and fields end up in logs and error responses: no request body, query or credentials in them. */
    private static String withoutQuery(String url) {
        var queryStart = url.indexOf('?');
        return queryStart < 0 ? url : url.substring(0, queryStart);
    }

    private static Map<String, Collection<String>> describingHeaders(Map<String, Collection<String>> headers) {
        var result = new TreeMap<String, Collection<String>>(String.CASE_INSENSITIVE_ORDER);
        headers.forEach((name, values) -> {
            if (DESCRIBING_HEADERS.stream().anyMatch(name::equalsIgnoreCase)) {
                result.put(name, List.copyOf(values));
            }
        });
        return result;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getBody() {
        return body;
    }

    public String getRequestUrl() {
        return requestUrl;
    }

    public String getRequestHttpMethod() {
        return requestHttpMethod;
    }

    /** Headers that describe the request (e.g. Content-Type); all others are left out. */
    public Map<String, Collection<String>> getRequestHeaders() {
        return requestHeaders;
    }
}
