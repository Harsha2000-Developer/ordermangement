package com.ecommerce.ordermanagement;

import jakarta.validation.Validator;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

final class ServiceClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2)).build();
    private final String service;
    private final RestClient rest;
    private final Validator validator;

    ServiceClient(String service, String baseUrl, Validator validator) {
        URI uri = URI.create(baseUrl);
        if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid base URL for " + service + " service");
        }
        this.service = service;
        this.validator = validator;
        var requests = new JdkClientHttpRequestFactory(HTTP);
        requests.setReadTimeout(Duration.ofSeconds(3));
        rest = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    <T> T get(Class<T> type, String path, Object... variables) {
        return validate(call(() -> rest.get().uri(path, variables).retrieve().body(type), true));
    }

    <T> T put(Class<T> type, String path, Object body, Object... variables) {
        return validate(call(() -> rest.put().uri(path, variables).body(body).retrieve().body(type), false));
    }

    void put(String path, Object... variables) {
        call(() -> rest.put().uri(path, variables).retrieve().toBodilessEntity(), false);
    }

    void delete(String path, Object... variables) {
        call(() -> rest.delete().uri(path, variables).retrieve().toBodilessEntity(), false);
    }

    private <T> T validate(T response) {
        if (response == null || !validator.validate(response).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid response from " + service + " service");
        }
        return response;
    }

    private <T> T call(Supplier<T> request, boolean referenceLookup) {
        try {
            return request.get();
        } catch (HttpClientErrorException.NotFound exception) {
            if (referenceLookup) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found in " + service + " service");
            }
            throw unavailable(exception);
        } catch (RestClientException exception) {
            throw unavailable(exception);
        }
    }

    private ResponseStatusException unavailable(RestClientException exception) {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Request to " + service + " service failed", exception);
    }
}
