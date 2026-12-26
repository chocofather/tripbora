package com.tripbora.controller.diary.api;

import com.tripbora.model.Diary;
import com.tripbora.model.DiaryCover;
import com.tripbora.model.DiaryCoverDesign;
import com.tripbora.model.DiaryCoverDesignElement;
import com.tripbora.model.DiaryCoverElement;
import com.tripbora.model.DiaryElement;
import com.tripbora.model.DiaryNotebookType;
import com.tripbora.model.DiaryPage;
import com.tripbora.service.file.PublicImagePaths;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

import static com.tripbora.security.CourseMemberApiSecurity.CACHE_CONTROL;

/** 사진은 권한 검사를 거치는 보기 URL만 노출하고 좌표와 순서는 서비스 조회값을 사용한다. */
public final class DiaryView {
    private static final Pattern PHOTO_URL = Pattern.compile("/diaries/(?:[0-9]+/(?:cover-image|(?:pages/[0-9]+|cover)/elements/[0-9]+/photo)|cover-designs/[0-9]+/elements/[0-9]+/photo|cover-library/assets/[0-9]+)");
    private DiaryView() {}

    public record Created(String id) {}
    public record Book(String id, String title, LocalDate startDate, LocalDate endDate, String coverStyle,
                       String notebookType, String coverUrl, boolean pinEnabled) {}
    public record Page(String id, LocalDate date, Integer order, String backgroundType, String paperColor,
                       String header, String headerFont, boolean headerBold, String content) {}
    public record Element(String id, String type, String text, String url, String styleType, String colorType,
                          String photoStyle, String textFont, String textColor, String stickerKind,
                          BigDecimal x, BigDecimal y, BigDecimal width, BigDecimal height, BigDecimal rotation,
                          Integer zIndex) {}
    public record Cover(String id, String baseCoverStyle, String backgroundColor, List<Element> elements) {}
    public record Design(String id, String name, String baseCoverStyle, String backgroundColor,
                         String sourceLibraryItemId, List<Element> elements) {}

    public static String key(Long id) {
        return id == null ? null : id.toString();
    }

    public static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CACHE_CONTROL).body(body);
    }

    public static ResponseEntity<Void> done() {
        return ResponseEntity.noContent().cacheControl(CACHE_CONTROL).build();
    }

    public static ResponseEntity<Created> created(String collection, Long id) {
        return ResponseEntity.created(URI.create(collection + "/" + id)).cacheControl(CACHE_CONTROL)
                .body(new Created(key(id)));
    }

    static Book book(Diary row) {
        String notebook = DiaryNotebookType.SPIRAL.getCode().equals(row.getNotebookType()) ? "SPIRAL" : "CLASSIC";
        return new Book(key(row.getId()), row.getTitle(), row.getStartDate(), row.getEndDate(), row.getCoverStyle(),
                notebook, row.getCoverViewUrl(), row.isPinEnabled());
    }

    static Page page(DiaryPage row) {
        return new Page(key(row.getId()), row.getPageDate(), row.getPageOrder(), row.getBackgroundType(),
                row.getPaperColor(), row.getPageHeader(), row.getPageHeaderFont(),
                Boolean.TRUE.equals(row.getPageHeaderBold()), row.getContent());
    }

    static Element element(DiaryElement row) {
        return new Element(key(row.getId()), row.getElementType(), row.getTextContent(), elementUrl(row.getElementType(), row.getViewUrl()),
                row.getStyleType(), row.getColorType(), row.getPhotoStyleCode(), row.getTextFont(), row.getTextColor(),
                row.getStickerKind(), row.getPositionX(), row.getPositionY(), row.getWidth(), row.getHeight(),
                row.getRotation(), row.getZIndex());
    }

    static Element element(DiaryCoverElement row) {
        return new Element(key(row.getId()), row.getElementType(), row.getTextContent(), elementUrl(row.getElementType(), row.getViewUrl()),
                row.getStyleType(), row.getColorType(), row.getPhotoStyleCode(), row.getTextFont(), row.getTextColor(),
                row.getStickerKind(), row.getPositionX(), row.getPositionY(), row.getWidth(), row.getHeight(),
                row.getRotation(), row.getZIndex());
    }

    static Element element(DiaryCoverDesignElement row) {
        return new Element(key(row.getId()), row.getElementType(), row.getTextContent(), elementUrl(row.getElementType(), row.getViewUrl()),
                row.getStyleType(), row.getColorType(), row.getPhotoStyleCode(), row.getTextFont(), row.getTextColor(),
                row.getStickerKind(), row.getPositionX(), row.getPositionY(), row.getWidth(), row.getHeight(),
                row.getRotation(), row.getZIndex());
    }

    static Cover cover(DiaryCover row, List<DiaryCoverElement> elements) {
        return new Cover(key(row.getId()), row.getBaseCoverStyle(), row.getBackgroundColor(),
                elements.stream().map(DiaryView::element).toList());
    }

    static Design design(DiaryCoverDesign row, List<DiaryCoverDesignElement> elements) {
        return new Design(key(row.getId()), row.getName(), row.getBaseCoverStyle(), row.getBackgroundColor(),
                key(row.getSourceLibraryItemId()), elements.stream().map(DiaryView::element).toList());
    }

    public static String elementUrl(String type, String url) {
        if (url == null) return null;
        if ("PHOTO".equals(type)) return PHOTO_URL.matcher(url).matches() ? url : null;
        if ("STICKER".equals(type) && PublicImagePaths.isPublic(url) && !url.contains("..")
                && !url.contains("%") && !url.contains("\\")) return url;
        return null;
    }
}
