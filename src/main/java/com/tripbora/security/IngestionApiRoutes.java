package com.tripbora.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** 가져오기 API는 기존 관리자 카탈로그와 여행정보의 접근 경계를 사용한다. */
public final class IngestionApiRoutes {
    public static final String DESTINATION_IMPORT = DestinationCatalogApiSecurity.DESTINATIONS + "/external-import";
    public static final String FESTIVAL_IMPORT = TravelInfoApiSecurity.FESTIVALS + "/external-import";
    public static final String IMAGE_IMPORT = DestinationCatalogApiSecurity.DESTINATIONS + "/{destinationId}/images";
    public static final String IMAGE_OPTIONS = IMAGE_IMPORT + "/import-options";
    public static final RequestMatcher OPTIONS_READ = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.GET, IMAGE_OPTIONS);

    private IngestionApiRoutes() {}
}
