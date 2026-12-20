package com.tripbora.service.course;

public record CourseCommentLanguageBackfillResult(
        long scanned,
        long updated,
        long undetermined
) {
}
