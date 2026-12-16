package com.tripbora.controller.admin.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.controller.course.api.CourseCatalogQuery;
import com.tripbora.controller.course.api.CourseCatalogResponse.ThemeSummary;
import com.tripbora.controller.course.api.CourseDetailResponse;
import com.tripbora.controller.course.api.CoursePublicMedia;
import com.tripbora.controller.course.api.CourseWriteInput;
import com.tripbora.controller.course.api.MemberCourseEditResponse.Country;
import com.tripbora.controller.course.api.MemberCourseEditResponse.Day;
import com.tripbora.dto.OfficialCourseListDto;
import com.tripbora.dto.CourseThemeDto;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.course.CourseCatalogService;
import com.tripbora.service.course.CourseService;
import com.tripbora.service.course.OfficialCourseAdminService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.tripbora.security.AdminCourseApiSecurity.COURSES;
import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 관리자 JSON 소비자를 기존 공식 코스의 작성·공개 정책에 연결한다. */
@RestController
@RequestMapping(path = COURSES, produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasRole('ADMIN')")
public class AdminOfficialCourseController {
    private final OfficialCourseAdminService officialCourses;
    private final CourseService courses;
    private final CourseWriteInput input;
    private final CoursePublicMedia media;

    public AdminOfficialCourseController(OfficialCourseAdminService officialCourses, CourseService courses,
                                         ObjectMapper json, @Value("${seo.site-base-url:}") String publicSiteBaseUrl) {
        this.officialCourses = officialCourses;
        this.courses = courses;
        this.input = new CourseWriteInput(json);
        this.media = new CoursePublicMedia(publicSiteBaseUrl);
    }

    @GetMapping
    public ResponseEntity<CoursePage> list(@RequestParam MultiValueMap<String, String> parameters) {
        var query = AdminCourseQuery.parse(parameters, Set.of("keyword", "status", "page"));
        String status = parameters.getFirst("status");
        var paging = query.paging(officialCourses.count(query.keyword(), status), OfficialCourseAdminService.PAGE_SIZE, 1);
        var rows = officialCourses.list(query.keyword(), status, paging.page()).stream().map(this::listItem).toList();
        return ok(new CoursePage(rows, paging));
    }

    @GetMapping("/options")
    public ResponseEntity<CourseOptions> options(@RequestParam MultiValueMap<String, String> parameters) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        return ok(new CourseOptions(courses.getCourseCountries(SupportedLanguage.KOREAN).stream().map(Country::from).toList(),
                themes(courses.getCourseThemes())));
    }

    @GetMapping("/{courseId}")
    public ResponseEntity<CourseEdit> detail(@PathVariable String courseId,
                                              @RequestParam MultiValueMap<String, String> parameters) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        var course = officialCourses.getForEdit(courseId(courseId));
        var days = course.getDays().stream().map(day -> Day.from(day, media)).toList();
        return ok(new CourseEdit(course.getId().toString(), course.getTitle(), course.getSummary(), course.getStatus(),
                course.getCountryNames(), cover(course.getCoverImageUrl()),
                course.getThemeIds().stream().map(Object::toString).toList(), days));
    }

    @GetMapping("/{courseId}/preview")
    public ResponseEntity<CourseDetailResponse> preview(@PathVariable String courseId,
                    @RequestParam MultiValueMap<String, String> parameters, @AuthenticationPrincipal CustomUserDetails admin) {
        CourseCatalogQuery.rejectQueryParameters(parameters);
        var course = officialCourses.preview(courseId(courseId), admin.getId());
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).header(HttpHeaders.CONTENT_LANGUAGE, "ko")
                .header("X-Robots-Tag", "noindex, nofollow").body(CourseDetailResponse.from(course, "TripBora", media));
    }

    @PostMapping
    public ResponseEntity<Created> create(HttpServletRequest request, @AuthenticationPrincipal CustomUserDetails admin) {
        AdminCourseQuery.rejectWriteQuery(request);
        Long id = officialCourses.create(input.readOfficial(request, true), admin.getId());
        return ResponseEntity.created(URI.create(COURSES + "/" + id)).cacheControl(CACHE_CONTROL)
                .body(new Created(id.toString()));
    }

    @PutMapping("/{courseId}")
    public ResponseEntity<Void> replace(@PathVariable String courseId, HttpServletRequest request,
                                         @AuthenticationPrincipal CustomUserDetails admin) {
        AdminCourseQuery.rejectWriteQuery(request);
        officialCourses.update(courseId(courseId), input.readOfficial(request, false), admin.getId());
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    private CourseListItem listItem(OfficialCourseListDto row) {
        String image = row.getRepresentativeImageUrl();
        return new CourseListItem(row.getId().toString(), row.getTitle(), row.getStatus(), cover(row.getCoverImageUrl()),
                media.isPublicImage(image) ? image : CourseCatalogService.FALLBACK_IMAGE_URL,
                row.getCountryNames(), row.getCountryLabel(), themes(row.getThemes()), row.getDayCount(),
                row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant());
    }

    private static List<ThemeSummary> themes(List<CourseThemeDto> themes) {
        return themes.stream().map(ThemeSummary::from).toList();
    }

    private String cover(String url) { return media.isPublicImage(url) ? url : null; }

    private static long courseId(String id) { return CourseCatalogQuery.requiredPublicId(id, "courseId"); }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).header(HttpHeaders.CONTENT_LANGUAGE, "ko").body(body);
    }

    record Created(String id) {}
    record CoursePage(List<CourseListItem> items, AdminCourseQuery.Paging paging) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record CourseListItem(String id, String title, String status, String coverImageUrl, String representativeImageUrl,
                          List<String> countryNames, String countryLabel, List<ThemeSummary> themes, int dayCount, Instant createdAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record CourseEdit(String id, String title, String summary, String status, List<String> countryNames,
                      String coverImageUrl, List<String> themeIds, List<Day> days) {}
    record CourseOptions(List<Country> countries, List<ThemeSummary> themes) {}
}
