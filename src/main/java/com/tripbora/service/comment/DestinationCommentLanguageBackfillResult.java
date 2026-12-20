package com.tripbora.service.comment;

public record DestinationCommentLanguageBackfillResult(
        long scanned,
        long updated,
        long undetermined
) {
}
