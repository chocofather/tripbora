package com.tripbora.service.post;

public record PostCommentLanguageBackfillResult(
        long scanned,
        long updated,
        long undetermined
) {
}
