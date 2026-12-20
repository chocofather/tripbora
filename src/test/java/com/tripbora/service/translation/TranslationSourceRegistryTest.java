package com.tripbora.service.translation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TranslationSourceRegistryTest {
    @Test
    void rejectsDuplicateReadersAtRegistration() {
        var first = mock(TranslationSourceReader.class);
        var second = mock(TranslationSourceReader.class);
        when(first.contentType()).thenReturn(TranslatableContentType.COURSE);
        when(second.contentType()).thenReturn(TranslatableContentType.COURSE);

        assertThatThrownBy(() -> new TranslationSourceRegistry(List.of(first, second)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("COURSE");
    }

    @Test
    void rejectsATypeWithNoRegisteredReader() {
        var registry = new TranslationSourceRegistry(List.of());

        assertThatThrownBy(() -> registry.get(TranslatableContentType.COURSE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("지원하지 않는 번역 콘텐츠 유형입니다.");
    }
}
