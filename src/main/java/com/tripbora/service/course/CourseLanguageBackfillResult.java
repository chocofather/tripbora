package com.tripbora.service.course;

public record CourseLanguageBackfillResult(
        long scanned,
        long titleUpdated,
        long contentUpdated,
        long undeterminedFields
) {
}
