package com.tripbora.controller.admin;

import com.tripbora.controller.travelinfo.TravelInfoApiView;
import com.tripbora.dto.*;
import com.tripbora.model.InfoImage;
import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.security.TravelInfoApiSecurity;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.travelinfo.FestivalAdminService;
import com.tripbora.service.travelinfo.FestivalRegistrationService;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.web.PublicContentResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static com.tripbora.web.PublicContentResponse.id;
import static com.tripbora.security.TravelInfoApiSecurity.*;

/** 여행정보·축제·카테고리 관리를 기존 검증과 저장 트랜잭션에 연결한다. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminTravelInfoApiController {
    private final TravelInfoService articles;
    private final FestivalRegistrationService festivalRegistration;
    private final FestivalAdminService festivalAdmin;
    private final InfoCategoryService categories;
    private final AdminTravelInfoInput input;

    record Created(String id, String imageWarning) {}
    record Row(String id, String title, TravelInfoScope scope, TravelInfoContentType contentType, String categoryId,
               String categoryName, Integer views, Boolean homeFeatured, Integer homeFeaturedOrder,
               Instant createdAt, LocalDate startDate, LocalDate endDate) {
        static Row from(AdminTravelInfoListItemDto row) {
            return new Row(PublicContentResponse.id(row.getId()), row.getTitle(), row.getScope(), row.getContentType(),
                    PublicContentResponse.id(row.getCategoryId()), row.getCategoryName(), row.getViews(), row.getHomeFeatured(),
                    row.getHomeFeaturedOrder(), row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(),
                    row.getStartDate(), row.getEndDate());
        }
    }

    record Article(String id, String title, String content, TravelInfoContentFormat contentFormat,
                   String structuredContent, TravelInfoScope scope, TravelInfoContentType contentType,
                   String categoryId, List<InfoPeriodForm> periods, boolean homeFeatured, Integer homeFeaturedOrder,
                   String thumbnailUrl, List<TravelInfoTranslationForm> translations) {}

    record Festival(String id, String title, String content, TravelInfoScope scope, String categoryId,
                    LocalDate startDate, LocalDate endDate, String eventPlace, String address, String playTime,
                    String useTime, String sponsor1, String sponsor1Tel, String sponsor2, String sponsor2Tel,
                    String contactTel, String homepageUrl, String thumbnailImageId, String ktoContentId,
                    List<TravelInfoTranslationForm> translations, List<FestivalInfoTranslationForm> festivalInfoTranslations,
                    List<FestivalImage> images) {}

    record FestivalImage(String id, String url, String sourceType, String sourceName, String sourceTitle,
                         String licenseType, Instant licenseCheckedAt, boolean main, boolean thumbnail, Integer orderIndex) {
        static FestivalImage from(InfoImage image) {
            return new FestivalImage(PublicContentResponse.id(image.getId()), TravelInfoApiView.image(image.getImageUrl()),
                    image.getSourceType(), image.getSourceName(), image.getSourceTitle(), image.getLicenseType(),
                    image.getLicenseCheckedAt() == null ? null : image.getLicenseCheckedAt().toInstant(),
                    Boolean.TRUE.equals(image.getIsMain()), Boolean.TRUE.equals(image.getIsThumbnail()), image.getOrderIndex());
        }
    }

    record Category(String id, String name, TravelInfoContentType contentType, Integer displayOrder,
                    Boolean isVisible, List<InfoCategoryTranslationForm> translations) {}

    @GetMapping(INFO)
    public List<Row> articles(@RequestParam(required = false) TravelInfoScope scope,
                              @RequestParam(required = false) TravelInfoContentType contentType,
                              @RequestParam(required = false) Long categoryId) {
        var type = contentType == TravelInfoContentType.GUIDE ? contentType : TravelInfoContentType.GENERAL;
        return browse(type == TravelInfoContentType.GUIDE ? null : scope, type, categoryId);
    }

    @GetMapping(INFO + "/{id}")
    public Article article(@PathVariable Long id) {
        var form = articles.getForm(id);
        return new Article(id(id), form.getTitle(), form.getContent(), form.getContentFormat(), form.getStructuredContent(),
                form.getScope(), form.getContentType(), id(form.getCategoryId()), form.getPeriods(),
                form.isHomeFeatured(), form.getHomeFeaturedOrder(), TravelInfoApiView.image(articles.getThumbnailUrl(id)),
                form.getTranslations());
    }

    @PostMapping(value = INFO, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createArticle(@RequestBody byte[] body,
                                                  @AuthenticationPrincipal CustomUserDetails admin) {
        return saveArticle(body, null, admin);
    }

    @PostMapping(value = INFO, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Created> createArticleWithImage(@RequestPart("article") byte[] body,
            @RequestPart(value = "thumbnail", required = false) MultipartFile file,
            @AuthenticationPrincipal CustomUserDetails admin) {
        return saveArticle(body, file, admin);
    }

    private ResponseEntity<Created> saveArticle(byte[] body, MultipartFile file, CustomUserDetails admin) {
        var form = articleInput(body, file);
        return created(INFO, articles.create(form, admin.getId()), null);
    }

    @PutMapping(value = INFO + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateArticle(@PathVariable Long id, @RequestBody byte[] body) {
        articles.update(id, articleInput(body, null));
    }

    @PutMapping(value = INFO + "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateArticleWithImage(@PathVariable Long id, @RequestPart("article") byte[] body,
                                       @RequestPart(value = "thumbnail", required = false) MultipartFile file) {
        articles.update(id, articleInput(body, file));
    }

    @DeleteMapping(INFO + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteArticle(@PathVariable Long id) {
        articles.delete(id);
    }

    @GetMapping(FESTIVALS)
    public List<Row> festivals(@RequestParam(required = false) TravelInfoScope scope,
                               @RequestParam(required = false) Long categoryId) {
        return browse(scope, TravelInfoContentType.FESTIVAL, categoryId);
    }

    @GetMapping(FESTIVALS + "/{id}")
    public Festival festival(@PathVariable Long id) {
        var data = festivalAdmin.getEditData(id);
        var form = data.form();
        return new Festival(id(id), form.getTitle(), form.getContent(), form.getScope(), id(form.getCategoryId()),
                form.getStartDate(), form.getEndDate(), form.getEventPlace(), form.getAddress(), form.getPlayTime(),
                form.getUseTime(), form.getSponsor1(), form.getSponsor1Tel(), form.getSponsor2(), form.getSponsor2Tel(),
                form.getContactTel(), form.getHomepageUrl(), id(form.getThumbnailImageId()), data.ktoContentId(),
                form.getTranslations(), form.getFestivalInfoTranslations(),
                data.images().stream().map(FestivalImage::from).toList());
    }

    @PostMapping(value = FESTIVALS, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createFestival(@RequestBody byte[] body,
                                                   @AuthenticationPrincipal CustomUserDetails admin) {
        var form = input.read(body, FestivalCreateForm.class, "categoryId");
        if (form.getKtoFestivalContentId() != null || form.getKtoThumbnailImageSelection() != null) {
            throw AdminTravelInfoInput.invalid();
        }
        var result = festivalRegistration.create(form, admin.getId());
        return created(FESTIVALS, result.festivalId(), result.imageWarning());
    }

    @PutMapping(value = FESTIVALS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateFestival(@PathVariable Long id, @RequestBody byte[] body) {
        festivalAdmin.update(id, input.read(body, FestivalEditForm.class, "categoryId", "thumbnailImageId"));
    }

    @DeleteMapping(FESTIVALS + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFestival(@PathVariable Long id) {
        festivalAdmin.delete(id);
    }

    @GetMapping(CATEGORIES)
    public List<Category> categories() {
        return categories.getAll().stream().map(row -> category(row, List.of())).toList();
    }

    @GetMapping(CATEGORIES + "/{id}")
    public Category category(@PathVariable Long id) {
        var row = categories.getById(id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return category(row, categories.getTranslationForms(id));
    }

    @PostMapping(value = CATEGORIES, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Created> createCategory(@RequestBody byte[] body) {
        return created(CATEGORIES, categories.create(input.read(body, InfoCategoryForm.class)), null);
    }

    @PutMapping(value = CATEGORIES + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateCategory(@PathVariable Long id, @RequestBody byte[] body) {
        categories.update(id, input.read(body, InfoCategoryForm.class));
    }

    @DeleteMapping(CATEGORIES + "/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable Long id) {
        categories.delete(id);
    }

    private static Category category(com.tripbora.model.InfoCategory row, List<InfoCategoryTranslationForm> translations) {
        return new Category(id(row.getId()), row.getName(), row.getContentType(), row.getDisplayOrder(),
                row.getIsVisible(), translations);
    }

    private List<Row> browse(TravelInfoScope scope, TravelInfoContentType type, Long categoryId) {
        return articles.getAdminList(scope, type, categoryId).stream().map(Row::from).toList();
    }

    private TravelInfoForm articleInput(byte[] body, MultipartFile thumbnail) {
        var form = input.read(body, TravelInfoForm.class, "categoryId");
        form.setThumbnailFile(thumbnail);
        return form;
    }

    private static ResponseEntity<Created> created(String path, Long id, String warning) {
        return ResponseEntity.created(URI.create(path + "/" + id)).body(new Created(id(id), warning));
    }
}
