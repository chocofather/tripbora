package com.tripbora.service.course;

import com.tripbora.model.translation.CourseCommentLanguageBackfillRow;
import com.tripbora.repository.course.CourseCommentMapper;
import com.tripbora.service.translation.DetectedLanguage;
import com.tripbora.service.translation.LocalContentLanguageDetector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CourseCommentLanguageBackfillService {
    private static final int MAX_BATCH_SIZE = 2_000;

    private final CourseCommentMapper mapper;
    private final LocalContentLanguageDetector languageDetector;
    private final int batchSize;

    public CourseCommentLanguageBackfillService(
            CourseCommentMapper mapper,
            LocalContentLanguageDetector languageDetector,
            @Value("${translation.backfill.course-comments.batch-size:500}") int batchSize) {
        this.mapper = mapper;
        this.languageDetector = languageDetector;
        this.batchSize = Math.max(1, Math.min(batchSize, MAX_BATCH_SIZE));
    }

    public CourseCommentLanguageBackfillResult run() {
        long cursor = 0L;
        long scanned = 0L;
        long updated = 0L;
        long undetermined = 0L;

        while (true) {
            List<CourseCommentLanguageBackfillRow> rows =
                    mapper.findUndeterminedLanguagesAfter(cursor, batchSize);
            if (rows == null || rows.isEmpty()) break;

            for (CourseCommentLanguageBackfillRow row : rows) {
                cursor = Math.max(cursor, row.getId());
                scanned++;
                DetectedLanguage detected = languageDetector.detect(row.getContent());
                if ("und".equals(detected.code())) {
                    undetermined++;
                    continue;
                }
                updated += mapper.updateDetectedLanguageIfUndetermined(
                        row.getId(), detected.code(), row.getContent(), row.getUpdatedAt());
            }
        }
        return new CourseCommentLanguageBackfillResult(scanned, updated, undetermined);
    }
}
