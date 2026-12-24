package com.tripbora.controller.travelinfo;

import com.tripbora.dto.FestivalDetailDto;
import com.tripbora.dto.TravelInfoDetailDto;
import com.tripbora.dto.TravelInfoListItemDto;
import com.tripbora.model.Bookmark;
import com.tripbora.model.FestivalInfo;
import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.User;
import com.tripbora.model.UserRole;
import com.tripbora.model.UserStatus;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.category.ReferenceNameLocalizationService;
import com.tripbora.service.travelinfo.FestivalDetailService;
import com.tripbora.service.travelinfo.TravelInfoService;
import com.tripbora.service.user.PurgeSqlRecorder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 목록과 상세의 HTML·REST 경로가 본인 북마크를 같은 SQL 한 번으로 표시하는지 확인한다.
 *
 * <p>여행정보 서비스는 실제 구현을 쓰고 DB에는 연결하지 않는다. 북마크 조회를 어느 모듈이 맡는지는 기대값에 넣지 않는다.
 */
class TravelInfoBookmarkDisplayTest {
    private static final Long MEMBER = 7L;
    private static final long PLAIN = 10L;
    private static final long SAVED = 20L;

    @TempDir Path uploads;
    private final List<String> statements = new ArrayList<>();
    private AnnotationConfigApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new PurgeSqlRecorder(new ArrayList<>(), this::execute)
                .context(Map.of("custom.upload-path", uploads.toString()), TravelInfoService.class);
        var articles = context.getBean(TravelInfoService.class);
        var festivals = mock(FestivalDetailService.class);
        when(festivals.getPublicDetail(anyLong())).thenAnswer(call -> new FestivalDetailDto(
                detail(call.getArgument(0), TravelInfoContentType.FESTIVAL), new FestivalInfo(), List.of()));
        var categories = mock(InfoCategoryService.class);
        var names = mock(ReferenceNameLocalizationService.class);
        var messages = new StaticMessageSource();
        messages.setUseCodeAsDefaultMessage(true);
        mvc = MockMvcBuilders.standaloneSetup(
                        new TravelInfoController(articles, festivals, categories, names, messages),
                        new PublicTravelInfoApiController(articles, festivals, categories, names))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setViewResolvers((name, locale) -> (model, request, response) -> { })
                .build();
    }

    @AfterEach
    void close() {
        SecurityContextHolder.clearContext();
        context.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/travel-info", "/travel-info?contentType=GUIDE", "/travel-info?contentType=FESTIVAL"})
    @SuppressWarnings("unchecked")
    void htmlListsMarkOnlyTheMembersBookmarksWithOneQuery(String url) throws Exception {
        var items = (List<TravelInfoListItemDto>) model(url, true).get("travelInfoList");
        assertThat(items).extracting(TravelInfoListItemDto::isBookmarked).containsExactly(false, true);
        assertBookmarkQueries(1);

        items = (List<TravelInfoListItemDto>) model(url, false).get("travelInfoList");
        assertThat(items).extracting(TravelInfoListItemDto::isBookmarked).containsOnly(false);
        assertBookmarkQueries(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/travel-info", "/api/v1/festivals"})
    void restListsMarkOnlyTheMembersBookmarksWithOneQuery(String url) throws Exception {
        assertThat(flags(url, true)).containsExactly("false", "true");
        assertBookmarkQueries(1);
        assertThat(flags(url, false)).containsExactly("false", "false");
        assertBookmarkQueries(0);
    }

    @ParameterizedTest
    @ValueSource(longs = {PLAIN, SAVED})
    void everyDetailRouteMarksTheMembersBookmarkWithoutChangingViewsAgain(long id) throws Exception {
        String expected = String.valueOf(id == SAVED);
        for (String url : List.of("/travel-info/", "/festivals/", "/api/v1/travel-info/", "/api/v1/festivals/")) {
            boolean festival = url.contains("festivals");
            for (boolean member : new boolean[]{true, false}) {
                String flag;
                if (url.startsWith("/api/")) {
                    flag = flags(url + id, member).get(0);
                } else {
                    Object shown = model(url + id, member).get(festival ? "festival" : "travelInfo");
                    flag = String.valueOf((shown instanceof FestivalDetailDto dto
                            ? dto.getTravelInfo() : (TravelInfoDetailDto) shown).isBookmarked());
                }
                assertThat(flag).as("%s member=%s", url, member).isEqualTo(member ? expected : "false");
                assertThat(statements.stream().filter("incrementPublicViews"::equals))
                        .as(url).hasSize(festival ? 0 : 1); // 축제의 조회수는 여기서 대체한 축제 상세 서비스가 올린다.
                assertBookmarkQueries(member ? 1 : 0);
            }
        }
    }

    private Map<String, Object> model(String url, boolean member) throws Exception {
        return request(url, member).getModelAndView().getModel();
    }

    /** 응답에 나온 순서대로 bookmarked 값을 읽는다. */
    private List<String> flags(String url, boolean member) throws Exception {
        String body = request(url, member).getResponse().getContentAsString();
        return java.util.regex.Pattern.compile("\"bookmarked\":(true|false)").matcher(body).results()
                .map(match -> match.group(1)).toList();
    }

    private MvcResult request(String url, boolean member) throws Exception {
        statements.clear();
        if (member) {
            var principal = principal();
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        } else {
            SecurityContextHolder.clearContext();
        }
        return mvc.perform(get(url)).andExpect(status().isOk()).andReturn();
    }

    private void assertBookmarkQueries(int count) {
        assertThat(statements.stream().filter(name -> name.startsWith("bookmark:"))).hasSize(count);
    }

    private Object execute(String method, String statement, Object[] arguments) {
        statements.add(statement.endsWith(" bookmarks") ? "bookmark:" + method : method);
        return switch (method) {
            case "findPublicList" -> List.of(item(PLAIN), item(SAVED));
            case "countPublicList" -> 2L;
            case "findBookmarkedTargetIds" -> {
                assertThat(arguments).containsExactly(MEMBER, "TRAVEL_INFO", List.of(PLAIN, SAVED));
                yield Set.of(SAVED);
            }
            case "findByUserAndTarget" -> {
                assertThat(arguments).startsWith(MEMBER, "TRAVEL_INFO");
                yield arguments[2].equals(SAVED) ? new Bookmark() : null;
            }
            case "incrementPublicViews" -> 1;
            case "findPublicDetailById" -> detail((Long) arguments[0], TravelInfoContentType.GENERAL);
            case "findMainImageByInfoId" -> null;
            case "findTranslationsByInfoId", "findTranslationsByInfoIds", "findInfoCategoryTranslationsByCategoryIds",
                 "findTranslationsByCategoryId", "findTranslationsByCategoryIds" -> List.of();
            default -> throw new AssertionError("예상하지 않은 SQL: " + method);
        };
    }

    private static TravelInfoListItemDto item(long id) {
        var item = new TravelInfoListItemDto();
        item.setId(id);
        item.setTitle("title");
        item.setContentType(TravelInfoContentType.GENERAL);
        return item;
    }

    private static TravelInfoDetailDto detail(Long id, TravelInfoContentType type) {
        var detail = new TravelInfoDetailDto();
        detail.setId(id);
        detail.setTitle("title");
        detail.setContent("<p>content</p>");
        detail.setContentType(type);
        detail.setContentFormat(TravelInfoContentFormat.QUILL);
        detail.setPeriods(List.of());
        return detail;
    }

    private static CustomUserDetails principal() {
        var user = new User();
        user.setId(MEMBER);
        user.setUserRole(UserRole.USER);
        user.setStatus(UserStatus.ACTIVE);
        user.setNickname("member");
        user.setUserPassword("unused");
        return new CustomUserDetails(user);
    }
}
