package com.tripbora.service.post;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.translation.PostCommentTranslationSource;
import com.tripbora.repository.post.PostCommentMapper;
import com.tripbora.service.translation.TranslatableContentType;
import com.tripbora.service.translation.TranslationSourceReader;
import com.tripbora.service.translation.TranslationSourceSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
public class PostCommentTranslationSourceReader implements TranslationSourceReader {
    private final PostCommentMapper mapper;

    @Override
    public TranslatableContentType contentType() {
        return TranslatableContentType.POST_COMMENT;
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisible(Long contentId) {
        return toSnapshot(mapper.findVisibleTranslationSource(contentId));
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisibleForUpdate(Long contentId) {
        return toSnapshot(mapper.findVisibleTranslationSourceForUpdate(contentId));
    }

    @Override
    public void correctSourceLanguage(TranslationSourceSnapshot snapshot, String detectedLanguage) {
        if (!"und".equals(snapshot.sourceLanguage())) return;
        if (SupportedLanguage.fromLanguageTag(detectedLanguage).isEmpty()) return;
        mapper.correctSourceLanguage(snapshot.contentId(), detectedLanguage, snapshot.updatedAt());
    }

    private Optional<TranslationSourceSnapshot> toSnapshot(PostCommentTranslationSource source) {
        if (source == null) return Optional.empty();
        String language = source.getSourceLanguage();
        if (language == null || language.isBlank()) language = "und";
        return Optional.of(new TranslationSourceSnapshot(
                contentType(), source.getContentId(), "content", source.getSourceText(),
                language, source.getUpdatedAt()));
    }
}
