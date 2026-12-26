package com.tripbora.repository;

import com.tripbora.testsupport.SchemaReference;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 여행 코스 댓글 사진 저장소 계약.
 * 아직 기존 댓글 저장/조회 흐름에는 연결하지 않는다.
 */
class CourseCommentImageMapperContractTest {

    @Test
    void insertStoresCommentIdUrlAndDisplayOrder() throws IOException {
        String insert = between(mapperXml(), "<insert id=\"insert\"", "</insert>");

        assertThat(insert)
                .contains("INSERT INTO course_comment_images")
                .contains("comment_id", "image_url", "display_order")
                .contains("#{commentId}", "#{imageUrl}", "#{displayOrder}")
                .contains("useGeneratedKeys=\"true\"");
    }

    @Test
    void findByCommentIdsReadsManyCommentsAtOnceInDisplayOrder() throws IOException {
        String select = between(mapperXml(), "<select id=\"findByCommentIds\"", "</select>");

        assertThat(select)
                .contains("FROM course_comment_images")
                .contains("comment_id IN")
                .contains("<foreach item=\"commentId\" collection=\"commentIds\"")
                // 댓글별 사진 순서를 보장한다
                .contains("ORDER BY comment_id, display_order")
                // 빈 목록으로 호출해도 IN () 로 깨지지 않는다
                .contains("1 = 0")
                // 컬럼 매핑은 resultMap 으로 명시한다
                .contains("resultMap=\"CourseCommentImageMap\"");
    }

    @Test
    void mapperInterfaceMatchesTheStatementsInXml() throws IOException {
        String mapper = readFile("src/main/java/com/tripbora/repository/course/"
                + "CourseCommentImageMapper.java");

        assertThat(mapper)
                .contains("int insert(CourseCommentImage image)")
                .contains("List<CourseCommentImage> findByCommentIds("
                        + "@Param(\"commentIds\") List<Long> commentIds)");
        // XML 네임스페이스가 인터페이스와 1:1 로 짝지어져 있어야 한다
        assertThat(mapperXml())
                .contains("namespace=\"com.tripbora.repository.course."
                        + "CourseCommentImageMapper\"");
    }

    @Test
    void commentAndImageStoragesStaySeparate() throws IOException {
        // 사진은 course_comment_images 매퍼만 다룬다 (댓글 매퍼는 계속 댓글 테이블만)
        assertThat(resource("/mapper/CourseCommentMapper.xml"))
                .doesNotContain("course_comment_images");
        // 다른 콘텐츠의 사진 테이블과 합치지 않는다
        assertThat(mapperXml())
                .doesNotContain("post_comment_images")
                .doesNotContain("destination_comment_images");
    }

    @Test
    void schemaDocumentKeepsCommentImagesInTheirOwnTable() throws IOException {
        String schema = readFile("docs/db/tripbora_schema_reference.md");

        assertThat(SchemaReference.table("course_comment_images"))
                .contains("UNIQUE KEY `uq_course_comment_images_order` (`comment_id`,`display_order`)")
                .contains("REFERENCES `course_comments` (`id`) ON DELETE CASCADE")
                .contains("CHECK ((`display_order` between 1 and 3))");
        // 코스 댓글 사진 저장소는 course_comment_images 하나뿐이다.
        // (레거시 단일 이미지 컬럼은 실제 DB 에서도 DROP 완료)
        String courseComments = between(schema, "CREATE TABLE `course_comments`", "ENGINE=InnoDB");
        assertThat(courseComments).doesNotContain("image_url");
    }

    @Test
    void commentCodeNoLongerDependsOnTheLegacyImageUrlColumn() throws IOException {
        // DB 에서 course_comments.image_url 을 DROP 했으므로 코드에도 흔적이 없어야 한다.
        assertThat(resource("/mapper/CourseCommentMapper.xml"))
                .doesNotContain("image_url");
        assertThat(readFile("src/main/java/com/tripbora/model/CourseComment.java"))
                .doesNotContain("imageUrl");
    }

    private String mapperXml() throws IOException {
        return resource("/mapper/CourseCommentImageMapper.xml");
    }

    private String resource(String path) throws IOException {
        try (InputStream input = getClass().getResourceAsStream(path)) {
            assertThat(input).as("resource %s", path).isNotNull();
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String readFile(String path) throws IOException {
        return new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(path)),
                StandardCharsets.UTF_8);
    }

    private String between(String source, String start, String end) {
        int startIndex = source.indexOf(start);
        int endIndex = source.indexOf(end, startIndex);
        assertThat(startIndex).as("start %s", start).isGreaterThanOrEqualTo(0);
        assertThat(endIndex).isGreaterThan(startIndex);
        return source.substring(startIndex, endIndex);
    }
}
