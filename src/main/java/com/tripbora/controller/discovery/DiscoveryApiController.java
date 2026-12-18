package com.tripbora.controller.discovery;

import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.controller.travelinfo.TravelInfoApiView;
import com.tripbora.service.discovery.HomeDiscoveryService;
import com.tripbora.service.search.GlobalSearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;

import static com.tripbora.security.DiscoveryApiSecurity.HOME;
import static com.tripbora.security.DiscoveryApiSecurity.SEARCH;

/** 기존 공개 홈 조합과 통합검색을 정해진 표시 필드로 제공한다. */
@RestController
@RequiredArgsConstructor
public class DiscoveryApiController {
    private static final Set<String> SEARCH_PARAMETERS = Set.of("q", "type", "page");

    private final HomeDiscoveryService home;
    private final GlobalSearchService search;

    @GetMapping(path = HOME, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DiscoveryApiView.Home> home(@RequestParam MultiValueMap<String, String> query, Locale locale) {
        CourseCatalogQuery.rejectQueryParameters(query);
        var language = TravelInfoApiView.language(locale);
        return TravelInfoApiView.ok(DiscoveryApiView.Home.from(home.load(language)), language);
    }

    @GetMapping(path = SEARCH, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<DiscoveryApiView.SearchPage> search(@RequestParam MultiValueMap<String, String> query,
                                                               Locale locale) {
        query.forEach((key, values) -> {
            if (!SEARCH_PARAMETERS.contains(key) || values.size() != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "지원하지 않거나 중복된 검색 조건입니다.");
            }
        });
        var language = TravelInfoApiView.language(locale);
        var page = search.search(query.getFirst("q"), query.getFirst("type"),
                GlobalSearchService.parsePage(query.getFirst("page")), language);
        return TravelInfoApiView.ok(DiscoveryApiView.SearchPage.from(page), language);
    }
}
