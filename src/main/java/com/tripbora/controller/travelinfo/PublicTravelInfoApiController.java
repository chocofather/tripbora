package com.tripbora.controller.travelinfo;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.dto.FestivalGalleryImageDto;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.web.PublicContentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.Locale;

import static com.tripbora.controller.travelinfo.TravelInfoApiView.*;
import static com.tripbora.web.PublicContentResponse.id;
import static com.tripbora.web.PublicContentResponse.language;
import static com.tripbora.web.PublicContentResponse.ok;

/** 공개 분류·언어 정책을 여행정보와 축제 v1 조회에 연결한다. */
@RestController
@RequiredArgsConstructor
public class PublicTravelInfoApiController {
    public static final String INFO = "/api/v1/travel-info";
    public static final String ARTICLE = INFO + "/{id}";
    public static final String CATEGORIES = INFO + "/categories";
    public static final String FESTIVALS = "/api/v1/festivals";
    public static final String FESTIVAL = FESTIVALS + "/{id}";

    private final TravelInfoService articles;
    private final FestivalDetailService festivals;
    private final InfoCategoryService categories;
    private final ReferenceNameLocalizationService names;

    record GalleryImage(String url, boolean main, Integer orderIndex, String sourceType,
                        String sourceName, String sourceTitle, String licenseCode, boolean noDerivatives) {
        static GalleryImage from(FestivalGalleryImageDto image) {
            return new GalleryImage(TravelInfoApiView.image(image.getImageUrl()), image.isMain(), image.getOrderIndex(),
                    image.getSourceType(), image.getSourceName(), image.getSourceTitle(), image.getLicenseCode(),
                    "KOGL_TYPE_3".equals(image.getLicenseCode()));
        }
    }

    record Festival(Detail article, String eventPlace, String address, String playTime, String useTime,
                    String sponsor1, String sponsor1Tel, String sponsor2, String sponsor2Tel, String contactTel,
                    String homepageUrl, List<GalleryImage> gallery) {}

    @GetMapping(INFO)
    public ResponseEntity<Page> articles(@RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String scope,
                                         @RequestParam(required = false) String contentType,
                                         @RequestParam(name = "categoryId", required = false) List<String> ids,
                                         @RequestParam(required = false) String eventStatus,
                                         @RequestParam(required = false) String sort,
                                         @RequestParam(defaultValue = "1") int page,
                                         @RequestParam(defaultValue = "12") int size,
                                         @AuthenticationPrincipal CustomUserDetails user, Locale locale) {
        return browse(keyword, scope, contentType, ids, eventStatus, sort, page, size, user, language(locale));
    }

    @GetMapping(FESTIVALS)
    public ResponseEntity<Page> festivals(@RequestParam(required = false) String keyword,
                                          @RequestParam(required = false) String scope,
                                          @RequestParam(name = "categoryId", required = false) List<String> ids,
                                          @RequestParam(required = false) String eventStatus,
                                          @RequestParam(required = false) String sort,
                                          @RequestParam(defaultValue = "1") int page,
                                          @RequestParam(defaultValue = "12") int size,
                                          @AuthenticationPrincipal CustomUserDetails user, Locale locale) {
        return browse(keyword, scope, "FESTIVAL", ids, eventStatus, sort, page, size, user, language(locale));
    }

    @GetMapping(CATEGORIES)
    public ResponseEntity<List<Category>> categories(
            @RequestParam(defaultValue = "GENERAL") TravelInfoContentType contentType, Locale locale) {
        var language = language(locale);
        return ok(categoryOptions(contentType, language), language);
    }

    @GetMapping(ARTICLE)
    public ResponseEntity<Detail> article(@PathVariable Long id,
                                         @AuthenticationPrincipal CustomUserDetails user, Locale locale) {
        requirePositive(id);
        if (festivals.isPublicFestival(id)) {
            return ResponseEntity.status(HttpStatus.TEMPORARY_REDIRECT).location(URI.create(FESTIVALS + "/" + id))
                    .cacheControl(CacheControl.noStore()).build();
        }
        var language = language(locale);
        var article = articles.getPublicDetail(id);
        articles.localizePublicDetail(article, language);
        articles.populatePublicDetailBookmark(article, userId(user));
        return ok(Detail.from(article, articles.getThumbnailUrl(id)), language);
    }

    @GetMapping(FESTIVAL)
    public ResponseEntity<Festival> festival(@PathVariable Long id,
                                             @AuthenticationPrincipal CustomUserDetails user, Locale locale) {
        requirePositive(id);
        var language = language(locale);
        var festival = festivals.getPublicDetail(id);
        var article = festival.getTravelInfo();
        articles.localizePublicDetail(article, language);
        articles.populatePublicDetailBookmark(article, userId(user));
        festivals.localizePublicDetail(festival, language);
        var gallery = festival.getGalleryImages().stream().map(GalleryImage::from)
                .filter(image -> image.url() != null).toList();
        return ok(new Festival(Detail.from(article, festival.getImageUrl()), festival.getEventPlace(),
                festival.getAddress(), festival.getPlayTime(), festival.getUseTime(), festival.getSponsor1(),
                festival.getSponsor1Tel(), festival.getSponsor2(), festival.getSponsor2Tel(), festival.getContactTel(),
                festival.getHomepageUrl(), gallery), language);
    }

    private ResponseEntity<Page> browse(String keyword, String scope, String type, List<String> ids,
                                        String status, String sort, int page, int size,
                                        CustomUserDetails user, SupportedLanguage language) {
        var rows = TravelInfoBrowse.read(articles, keyword, scope, type, ids, status, sort,
                page, size, language, userId(user));
        return ok(new Page(rows.travelInfoList().stream().map(Card::from).toList(), rows.safePage(), rows.safeSize(),
                rows.totalCount(), rows.totalPages(), rows.safeKeyword(), rows.safeScope(), rows.safeContentType(),
                rows.safeCategoryIds().stream().map(PublicContentResponse::id).toList(), rows.safeEventStatus(),
                rows.safeSort(), categoryOptions(rows.safeContentType(), language)), language);
    }

    private List<Category> categoryOptions(TravelInfoContentType type, SupportedLanguage language) {
        var rows = categories.getVisibleByContentType(type);
        var localized = names.localizeInfoCategories(rows, language);
        return rows.stream().map(row -> new Category(id(row.getId()),
                localized.getOrDefault(row.getId(), row.getName()), row.getContentType())).toList();
    }

    private static Long userId(CustomUserDetails user) {
        return user == null ? null : user.getId();
    }

    private static void requirePositive(Long id) {
        if (id <= 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
