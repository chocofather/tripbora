package com.tripbora.repository;

import com.tripbora.model.TravelInfoContentFormat;
import com.tripbora.testsupport.SchemaReference;
import org.apache.ibatis.type.EnumTypeHandler;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TravelInfoMapperContractTest {

    @Test
    void adminListJoinsCategoryAndUsesAllFiltersWithStableOrder() throws IOException {
        String mapper = mapper();
        String query = between(mapper, "<select id=\"findAdminList\"", "</select>");

        assertThat(query)
                .contains("FROM travel_info ti")
                .contains("JOIN info_categories ic ON ic.id = ti.category_id")
                .contains("<if test=\"scope != null\">")
                .contains("<if test=\"contentType != null\">")
                .contains("<if test=\"categoryId != null\">")
                .contains("ORDER BY ti.created_at DESC, ti.id DESC")
                .doesNotContain("UPDATE travel_info", "views = views + 1");
    }

    @Test
    void adminListIncludesOneStableFestivalPeriodForFestivalManagement() throws IOException {
        String mapper = mapper();
        String resultMap = between(mapper, "<resultMap id=\"AdminListResultMap\"", "</resultMap>");
        String query = between(mapper, "<select id=\"findAdminList\"", "</select>");

        assertThat(resultMap)
                .contains("property=\"startDate\" column=\"start_date\"")
                .contains("property=\"endDate\" column=\"end_date\"");
        assertThat(query)
                .contains("LEFT JOIN info_periods festival_period")
                .contains("festival_period.info_id = ti.id")
                .contains("ti.content_type = 'FESTIVAL'")
                .contains("ORDER BY period_candidate.start_date ASC, period_candidate.end_date ASC, period_candidate.id ASC")
                .contains("festival_period.start_date", "festival_period.end_date");
    }

    @Test
    void publicListAndCountShareVisibleCategoryAndOptionalFilters() throws IOException {
        String mapper = mapper();
        String filters = between(mapper, "<sql id=\"PublicListFilters\"", "</sql>");
        // 목록은 후보를 고르는 조각과 줄 세우는 조각으로 나뉘어 있다.
        String list = between(mapper, "<sql id=\"PublicListPage\">", "</sql>")
                + between(mapper, "<sql id=\"PublicListCandidateOrder\">", "</sql>");
        String count = between(mapper, "<select id=\"countPublicList\"", "</select>");

        assertThat(filters)
                .contains("ic.is_visible = 1")
                .contains("<if test=\"scope != null\">", "ti.scope = #{scope}")
                .contains("<if test=\"contentType != null\">", "ti.content_type = #{contentType}")
                .contains("<if test=\"categoryIds != null and !categoryIds.isEmpty()\">")
                .contains("AND ti.category_id IN")
                .contains("<foreach collection=\"categoryIds\"")
                .contains("item=\"categoryId\"")
                .contains("open=\"(\"", "separator=\",\"", "close=\")\"")
                .contains("#{categoryId}")
                .contains("<if test=\"keywordPattern != null and !keywordPattern.isEmpty()\">")
                .contains("AND (")
                .contains("ti.title LIKE CONCAT('%', #{keywordPattern}, '%') ESCAPE '!'")
                .contains("<if test=\"koreanPattern != null and !koreanPattern.isEmpty()\">")
                .contains("OR REGEXP_LIKE(ti.title, #{koreanPattern})")
                .doesNotContain(
                        "ti.content LIKE", "ic.name LIKE", "${keywordPattern}", "${koreanPattern}")
                .doesNotContain("ti.category_id = #{categoryId}");
        assertThat(list)
                .contains("<include refid=\"PublicListFilters\"/>")
                .contains("<choose>", "<when test=\"sort == 'views'\">")
                .contains("ORDER BY ti.views DESC, ti.created_at DESC, ti.id DESC")
                .contains("<otherwise>")
                .contains("ORDER BY ti.created_at DESC, ti.id DESC")
                .contains("LIMIT #{limit}")
                .contains("OFFSET #{offset}")
                .doesNotContain("${sort}");
        assertThat(count)
                .contains("SELECT COUNT(*)")
                .contains("JOIN info_categories ic ON ic.id = ti.category_id")
                .contains("<include refid=\"PublicListFilters\"/>")
                .doesNotContain("LIMIT", "ORDER BY");
    }

    @Test
    void publicListUsesFestivalThumbnailBeforeMainAndKeepsGeneralMainPolicy() throws IOException {
        String mapper = mapper();
        // 대표 이미지와 대표기간은 각각 조각으로 빠졌다.
        // 대표 이미지는 쪽을 자른 뒤 남은 줄(page)에 대해서만 찾는다.
        String query = between(mapper, "<sql id=\"PublicListThumbnail\">", "</sql>")
                + between(mapper, "<sql id=\"PublicListPage\">", "</sql>")
                + between(mapper, "<sql id=\"RepresentativePeriodJoin\">", "</sql>");

        assertThat(query)
                .contains("SELECT ii.image_url")
                .contains("FROM info_images ii")
                .contains("ii.info_id = page.id")
                .contains("ti.content_type = 'FESTIVAL'")
                .contains("ii.is_thumbnail = 1")
                .contains("ii.is_main = 1")
                .contains("CASE", "THEN 0", "ELSE 1")
                .contains("ii.order_index ASC, ii.id ASC")
                .contains("AS thumbnail_url")
                .doesNotContain("JOIN info_images");
        assertThat(query)
                .contains("LEFT JOIN info_periods representative_period")
                .contains("ON representative_period.id = (")
                .contains("period_candidate.info_id = ti.id")
                .contains("ti.content_type = 'FESTIVAL'")
                .contains("period_candidate.start_date &lt;= CURDATE()")
                .contains("period_candidate.end_date >= CURDATE()")
                .contains("period_candidate.start_date > CURDATE()")
                .contains("period_candidate.end_date &lt; CURDATE()")
                .contains("representative_period.start_date")
                .contains("representative_period.end_date")
                .doesNotContain("MIN(", "MAX(");
        assertThat(countOccurrences(query, "LIMIT 1")).isEqualTo(2);
    }

    @Test
    void publicDetailSelectsOnlyPublicFieldsFromVisibleCategories() throws IOException {
        String query = between(mapper(), "<select id=\"findPublicDetailById\"", "</select>");
        String projection = between(query, "SELECT", "FROM travel_info ti");

        assertThat(query)
                .contains("JOIN info_categories ic ON ic.id = ti.category_id")
                .contains("WHERE ti.id = #{id}")
                .contains("ic.is_visible = 1")
                .contains("ic.name AS category_name")
                .doesNotContain("info_images", "thumbnail_url");
        assertThat(projection)
                .contains("ti.id", "ti.title", "ti.content", "ti.views")
                .contains("ti.created_at", "ti.updated_at")
                // 카테고리 번호는 이름을 언어별로 바꿀 때 쓴다. 목록에서도 이미 공개하는 값이다.
                .contains("ti.category_id")
                // 작성자는 공개 화면에 내보내지 않는다.
                .doesNotContain("ti.user_id");
    }

    @Test
    void publicBookmarkTargetLocksOnlyVisibleTravelInfoWithoutIncrementingViews()
            throws IOException {
        String query = between(mapper(),
                "<select id=\"findPublicBookmarkTargetForUpdate\"", "</select>");

        assertThat(query)
                .contains("SELECT ti.id")
                .contains("JOIN info_categories ic ON ic.id = ti.category_id")
                .contains("WHERE ti.id = #{id}")
                .contains("ic.is_visible = 1")
                .contains("FOR UPDATE")
                .doesNotContain("views", "content", "SET ti.");
    }

    @Test
    void publicViewIncrementIsAtomicVisibleOnlyAndPreservesContentUpdatedAt() throws IOException {
        String update = between(mapper(), "<update id=\"incrementPublicViews\"", "</update>");

        assertThat(update)
                .contains("UPDATE travel_info ti")
                .contains("JOIN info_categories ic")
                .contains("ic.id = ti.category_id")
                .contains("ic.is_visible = 1")
                .contains("ti.views = ti.views + 1")
                .contains("ti.updated_at = ti.updated_at")
                .contains("WHERE ti.id = #{id}")
                .doesNotContain("FOR UPDATE");
    }

    @Test
    void travelInfoInsertUsesGeneratedKeyAndServerManagedViews() throws IOException {
        String insert = between(mapper(), "<insert id=\"insertTravelInfo\"", "</insert>");

        assertThat(insert)
                .contains("useGeneratedKeys=\"true\"")
                .contains("keyProperty=\"id\"")
                .contains("INSERT INTO travel_info")
                .contains("title, content, content_format, structured_content,")
                .contains("scope, content_type, category_id, views, user_id")
                .contains("#{title}, #{content}, #{contentFormat}, #{structuredContent},")
                .contains("#{categoryId}, 0, #{userId}");
    }

    @Test
    void singleRowReadsCarryContentFormatButUpdateLeavesItUntouched() throws IOException {
        String mapper = mapper();
        String resultMap = between(mapper,
                "<resultMap id=\"TravelInfoResultMap\"", "</resultMap>");
        String update = between(mapper, "<update id=\"updateTravelInfo\"", "</update>");

        assertThat(resultMap)
                .contains("<result property=\"contentFormat\" column=\"content_format\"/>")
                .contains("<result property=\"structuredContent\" column=\"structured_content\"/>");
        for (String select : List.of("findById", "findByIdForUpdate")) {
            assertThat(between(mapper, "<select id=\"" + select + "\"", "</select>"))
                    .contains("content, content_format, structured_content, scope");
        }
        // 작성 방식은 등록 때 정해진다. 기존 수정 SQL 은 두 컬럼을 건드리지 않는다.
        assertThat(update).doesNotContain("content_format", "structured_content");

        String publicDetailMap = between(mapper,
                "<resultMap id=\"PublicDetailResultMap\"", "</resultMap>");
        assertThat(publicDetailMap)
                .contains("<result property=\"contentFormat\" column=\"content_format\"/>")
                .contains("<result property=\"structuredContentJson\" column=\"structured_content\"/>");
        assertThat(between(mapper, "<select id=\"findPublicDetailById\"", "</select>"))
                .contains("ti.content,", "ti.content_format,", "ti.structured_content,")
                .doesNotContain("SELECT *", "ti.*");
    }

    @Test
    void structuredContentHasItsOwnGuardedUpdate() throws IOException {
        String update = between(mapper(), "<update id=\"updateStructuredContent\"", "</update>");

        // 원문 JSON 만 바꾸고, 작성 방식이 STRUCTURED 인 줄에만 쓴다. (QUILL 글에 JSON 이 생기지 않게)
        assertThat(update)
                .contains("SET structured_content = #{structuredContent}")
                .contains("WHERE id = #{id}")
                .contains("AND content_format = 'STRUCTURED'")
                .doesNotContain("SET content_format", ", content_format", "title =", "category_id =");
    }

    @Test
    void contentImageReferenceCountLooksOnlyAtStructuredArticles() throws IOException {
        String select = between(mapper(), "<select id=\"countStructuredContentReferences\"", "</select>");

        // 파일을 지우기 전 확인. JSON 경로 함수 없이 STRUCTURED 줄의 JSON 글자 안에 url 이 있는지만 본다.
        assertThat(select)
                .contains("SELECT COUNT(*)")
                .contains("FROM travel_info")
                .contains("WHERE content_format = 'STRUCTURED'")
                .contains("CAST(structured_content AS CHAR) LIKE CONCAT('%', #{imageUrl}, '%')")
                .doesNotContain("${");
    }

    @Test
    void unknownStoredContentFormatFailsInsteadOfFallingBackToQuill() throws Exception {
        // MyBatisConfig 의 기본 enum 변환(EnumTypeHandler)은 이름 그대로 valueOf 한다.
        EnumTypeHandler<TravelInfoContentFormat> handler =
                new EnumTypeHandler<>(TravelInfoContentFormat.class);
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getString("content_format")).thenReturn("STRUCTURED", "HTML");

        assertThat(handler.getResult(resultSet, "content_format"))
                .isEqualTo(TravelInfoContentFormat.STRUCTURED);
        assertThatThrownBy(() -> handler.getResult(resultSet, "content_format"))
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updatePreservesViewsAndUserAndPeriodQueriesUseInfoPeriods() throws IOException {
        String mapper = mapper();
        String update = between(mapper, "<update id=\"updateTravelInfo\"", "</update>");
        String periods = between(mapper, "<select id=\"findPeriodsByInfoId\"", "</select>");
        String periodInsert = between(mapper, "<insert id=\"insertPeriod\"", "</insert>");
        String periodDelete = between(mapper, "<delete id=\"deletePeriodsByInfoId\"", "</delete>");

        assertThat(update)
                .contains("UPDATE travel_info")
                .doesNotContain("views =", "user_id =");
        assertThat(periods)
                .contains("FROM info_periods")
                .contains("ORDER BY start_date ASC, end_date ASC, id ASC");
        assertThat(periodInsert).contains("INSERT INTO info_periods (start_date, end_date, info_id)");
        assertThat(periodDelete).contains("DELETE FROM info_periods", "WHERE info_id = #{infoId}");
    }

    @Test
    void homeHeroReadsOnlyFeaturedGeneralOrGuideWithVisibleCategoryAndMainImageInOrder()
            throws IOException {
        String hero = between(mapper(), "<select id=\"findHomeHeroItems\"", "</select>");

        assertThat(hero)
                // 공개 목록과 같은 결과 모양·대표 이미지 규칙을 쓴다. (축제가 아닌 유형은 is_main)
                .contains("resultMap=\"PublicListResultMap\"")
                .contains("<include refid=\"PublicListThumbnail\"/>")
                .contains("TravelInfoContentType@GENERAL")
                .contains("JOIN info_categories ic ON ic.id = ti.category_id AND ic.is_visible = 1")
                .contains("WHERE ti.is_home_featured = 1")
                .contains("AND ti.content_type IN ('GENERAL', 'GUIDE')")
                // 대표 이미지가 없는 글은 LIMIT 전에 빼야 5개가 채워진다.
                .contains("main_image.info_id = ti.id AND main_image.is_main = 1")
                .contains("ORDER BY ti.home_featured_order ASC, ti.id ASC\n            LIMIT #{limit}")
                .contains("ORDER BY page.home_featured_order ASC, page.id ASC")
                .doesNotContain("FESTIVAL'", "festival_info");
        assertThat(hero.indexOf("main_image.is_main = 1")).isLessThan(hero.indexOf("LIMIT #{limit}"));
    }

    @Test
    void homeFeaturedIsSavedSeparatelyFromTheSharedUpdate() throws IOException {
        String mapper = mapper();
        String update = between(mapper, "<update id=\"updateTravelInfo\"", "</update>");
        String homeFeatured = between(mapper, "<update id=\"updateHomeFeatured\"", "</update>");

        // 축제 화면도 쓰는 공용 update 는 메인 추천 칸을 건드리지 않는다.
        assertThat(update).doesNotContain("is_home_featured", "home_featured_order");
        assertThat(homeFeatured)
                .contains("SET is_home_featured = #{homeFeatured},")
                .contains("home_featured_order = #{homeFeaturedOrder}")
                .contains("WHERE id = #{id}");
    }

    @Test
    void imageQueriesMapThumbnailRoleAndKeepMainAndGalleryOrdering() throws IOException {
        String mapper = mapper();
        String findOne = between(mapper, "<select id=\"findMainImageByInfoId\"", "</select>");
        String findGallery = between(mapper, "<select id=\"findImagesByInfoId\"", "</select>");
        String findAllUrls = between(mapper, "<select id=\"findMainImageUrlsByInfoId\"", "</select>");
        String insert = between(mapper, "<insert id=\"insertInfoImage\"", "</insert>");
        String clearThumbnail = between(mapper, "<update id=\"clearThumbnailsByInfoId\"", "</update>");
        String setThumbnail = between(mapper, "<update id=\"setThumbnailByIdAndInfoId\"", "</update>");
        String resultMap = between(mapper, "<resultMap id=\"InfoImageResultMap\"", "</resultMap>");
        String delete = between(mapper, "<delete id=\"deleteMainImagesByInfoId\"", "</delete>");

        assertThat(findOne)
                .contains("FROM info_images")
                .contains("info_id = #{infoId}")
                .contains("is_main = 1")
                .contains("ORDER BY order_index ASC, id ASC")
                .contains("LIMIT 1");
        assertThat(findAllUrls)
                .contains("SELECT image_url")
                .contains("FROM info_images")
                .contains("is_main = 1")
                .contains("ORDER BY order_index ASC, id ASC")
                .doesNotContain("LIMIT 1");
        assertThat(findGallery)
                .contains("FROM info_images")
                .contains("WHERE info_id = #{infoId}")
                .contains("ORDER BY order_index ASC, id ASC")
                .doesNotContain("is_main = 1", "source_image_url AS image_url");
        assertThat(insert)
                .contains("INSERT INTO info_images")
                .contains("image_url, source_type, source_name, external_content_id, source_title")
                .contains("license_type, source_image_url, license_checked_at")
                .contains("COALESCE(#{sourceType}, 'ADMIN_UPLOAD')")
                .contains("#{imageUrl}", "#{sourceName}", "#{externalContentId}", "#{sourceTitle}")
                .contains("#{licenseType}", "#{sourceImageUrl}", "#{licenseCheckedAt}")
                .contains("#{isMain}", "COALESCE(#{isThumbnail}, 0)", "#{orderIndex}", "#{infoId}", "NOW()")
                .contains("useGeneratedKeys=\"true\"");
        assertThat(resultMap)
                .contains("property=\"sourceType\" column=\"source_type\"")
                .contains("property=\"sourceName\" column=\"source_name\"")
                .contains("property=\"externalContentId\" column=\"external_content_id\"")
                .contains("property=\"sourceTitle\" column=\"source_title\"")
                .contains("property=\"licenseType\" column=\"license_type\"")
                .contains("property=\"sourceImageUrl\" column=\"source_image_url\"")
                .contains("property=\"licenseCheckedAt\" column=\"license_checked_at\"");
        assertThat(resultMap)
                .contains("property=\"isThumbnail\" column=\"is_thumbnail\"");
        assertThat(clearThumbnail)
                .contains("UPDATE info_images", "SET is_thumbnail = 0")
                .contains("WHERE info_id = #{infoId}")
                .doesNotContain("is_main");
        assertThat(setThumbnail)
                .contains("UPDATE info_images", "SET is_thumbnail = 1")
                .contains("WHERE id = #{imageId}", "AND info_id = #{infoId}")
                .doesNotContain("is_main");
        assertThat(delete)
                .contains("DELETE FROM info_images")
                .contains("info_id = #{infoId}")
                .contains("is_main = 1");
    }

    @Test
    void mapperDoesNotReferenceExcludedDomains() throws IOException {
        assertThat(mapper())
                .doesNotContain("events", "destinations");
    }

    @Test
    void schemaReferenceDocumentsThumbnailRoleAndInfoImageCascade() throws IOException {
        assertThat(SchemaReference.table("info_images"))
                .contains("`is_main` tinyint(1) NOT NULL DEFAULT '0',\n"
                        + "  `is_thumbnail` tinyint(1) NOT NULL DEFAULT '0',\n"
                        + "  `order_index`")
                .contains("FOREIGN KEY (`info_id`) REFERENCES `travel_info` (`id`) ON DELETE CASCADE");
    }

    @Test
    void schemaReferenceAllowsFestivalRootDeleteToCascadeEveryFestivalChild() throws IOException {
        String schema = Files.readString(
                Path.of("docs/db/tripbora_schema_reference.md"), StandardCharsets.UTF_8);

        for (String table : new String[]{"festival_info", "info_periods", "info_images"}) {
            String createTable = between(schema, "CREATE TABLE `" + table + "`", ") ENGINE=InnoDB");
            assertThat(createTable)
                    .as(table)
                    .contains("REFERENCES `travel_info` (`id`) ON DELETE CASCADE");
        }
    }

    private String mapper() throws IOException {
        try (InputStream input = getClass().getResourceAsStream("/mapper/TravelInfoMapper.xml")) {
            assertThat(input).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String between(String source, String start, String end) {
        int startIndex = source.indexOf(start);
        int endIndex = source.indexOf(end, startIndex);
        assertThat(startIndex).isGreaterThanOrEqualTo(0);
        assertThat(endIndex).isGreaterThan(startIndex);
        return source.substring(startIndex, endIndex);
    }

    private int countOccurrences(String source, String value) {
        return source.split(java.util.regex.Pattern.quote(value), -1).length - 1;
    }
}
