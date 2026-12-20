package com.tripbora.service.post;

public record UserPostLanguageBackfillResult(
        long scanned,
        long titleUpdated,
        long contentUpdated,
        long undeterminedFields
) {
}
