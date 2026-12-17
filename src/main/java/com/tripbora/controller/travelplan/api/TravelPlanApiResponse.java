package com.tripbora.controller.travelplan.api;

import org.springframework.http.ResponseEntity;

import java.net.URI;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

final class TravelPlanApiResponse {
    private TravelPlanApiResponse() {}

    static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(body);
    }

    static <T> ResponseEntity<T> empty() {
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    static <T> ResponseEntity<T> created(String location, T body) {
        return ResponseEntity.created(URI.create(location)).cacheControl(CACHE_CONTROL).body(body);
    }
}
