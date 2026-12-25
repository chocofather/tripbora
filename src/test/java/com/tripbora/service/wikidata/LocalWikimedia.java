package com.tripbora.service.wikidata;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.service.kto.KtoPhotoDownloadService;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.stream.Collectors;

/** 다른 패키지의 흐름 테스트가 실제 Wikidata 등록 준비 서비스를 로컬 모의 서버에 연결해 쓰게 한다. */
public final class LocalWikimedia {
    private LocalWikimedia() {
    }

    /**
     * 재검증 규칙과 병렬 처리, 요청 제한은 운영 코드 그대로다. API 주소만 로컬 서버로 바꾼다.
     *
     * @param context 지역 조회 서비스({@code CountryCategoryService})가 이미 등록된 컨텍스트
     */
    public static void register(AnnotationConfigApplicationContext context, String server,
                                KtoPhotoDownloadService downloads, ObjectMapper json) {
        var limiter = new ExternalApiRateLimiter();
        var wikidata = new WikidataApiClient(RestClient.create(server + "/wikidata"), limiter);
        var wikipedia = new WikipediaApiClient(List.of("ko", "en", "ja", "zh").stream().collect(Collectors.toMap(
                language -> language, language -> RestClient.create(server + "/pedia/" + language))), limiter);
        var commons = new CommonsApiClient(RestClient.create(server + "/commons"), json, limiter);
        context.registerBean(WikidataApiClient.class, () -> wikidata);
        context.registerBean(WikipediaApiClient.class, () -> wikipedia);
        context.registerBean(WikidataAutofillCache.class, () -> new WikidataAutofillCache(wikidata));
        context.registerBean(CommonsPhotoImportService.class, () -> new CommonsPhotoImportService(
                new CommonsPhotoPreviewService(wikidata, commons, context.getBean(WikidataAutofillCache.class)),
                commons, downloads, json, limiter));
        context.registerBean(WikidataDestinationService.class);
        context.registerBean(WikipediaDescriptionService.class);
        context.registerBean(WikidataRegistrationService.class);
    }
}
