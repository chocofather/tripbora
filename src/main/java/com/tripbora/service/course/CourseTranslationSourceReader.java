package com.tripbora.service.course;

import com.tripbora.config.i18n.SupportedLanguage;
import com.tripbora.model.translation.CourseTranslationSource;
import com.tripbora.repository.course.CourseMapper;
import com.tripbora.service.post.PostContentSanitizer;
import com.tripbora.service.translation.TranslatableContentType;
import com.tripbora.service.translation.TranslationSourceReader;
import com.tripbora.service.translation.TranslationSourceSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@RequiredArgsConstructor
public class CourseTranslationSourceReader implements TranslationSourceReader {
    private static final String TITLE = "title";
    private static final String CONTENT = "content";

    private final CourseMapper mapper;
    private final PostContentSanitizer contentSanitizer;

    @Override
    public TranslatableContentType contentType() {
        return TranslatableContentType.COURSE;
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisible(Long contentId) {
        return findVisible(contentId, CONTENT);
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisible(Long contentId, String sourceField) {
        return toSnapshot(mapper.findVisibleTranslationSource(contentId), sourceField);
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisibleForUpdate(Long contentId) {
        return findVisibleForUpdate(contentId, CONTENT);
    }

    @Override
    public Optional<TranslationSourceSnapshot> findVisibleForUpdate(
            Long contentId, String sourceField) {
        return toSnapshot(mapper.findVisibleTranslationSourceForUpdate(contentId), sourceField);
    }

    @Override
    public void correctSourceLanguage(TranslationSourceSnapshot snapshot, String detectedLanguage) {
        if (!"und".equals(snapshot.sourceLanguage())) return;
        if (SupportedLanguage.fromLanguageTag(detectedLanguage).isEmpty()) return;
        if (TITLE.equals(snapshot.sourceField())) {
            mapper.correctTitleSourceLanguage(
                    snapshot.contentId(), detectedLanguage, snapshot.updatedAt());
        } else if (CONTENT.equals(snapshot.sourceField())) {
            mapper.correctContentSourceLanguage(
                    snapshot.contentId(), detectedLanguage, snapshot.updatedAt());
        }
    }

    private Optional<TranslationSourceSnapshot> toSnapshot(
            CourseTranslationSource source, String sourceField) {
        if (source == null) return Optional.empty();
        if (TITLE.equals(sourceField)) {
            return snapshot(source, TITLE, source.getTitle(),
                    source.getTitleSourceLanguage(), "text/plain");
        }
        if (CONTENT.equals(sourceField)) {
            return snapshot(source, CONTENT, contentSanitizer.sanitize(source.getContent()),
                    source.getContentSourceLanguage(), "text/html");
        }
        return Optional.empty();
    }

    private Optional<TranslationSourceSnapshot> snapshot(
            CourseTranslationSource source,
            String sourceField,
            String text,
            String sourceLanguage,
            String mimeType) {
        if (text == null) return Optional.empty();
        String language = sourceLanguage == null || sourceLanguage.isBlank()
                ? "und" : sourceLanguage;
        return Optional.of(new TranslationSourceSnapshot(
                contentType(), source.getContentId(), sourceField, text,
                language, source.getUpdatedAt(), mimeType));
    }
}
