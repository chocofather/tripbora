package com.tripbora.controller.course.api;

import com.tripbora.service.file.PublicImagePaths;
import org.jsoup.Jsoup;

import java.net.URI;
import java.util.regex.Pattern;

/** 코스 v1 응답에 정적 공개 경로와 공개 호스트의 이미지 주소만 내보낸다. */
public final class CoursePublicMedia {
    /** v1 응답에 표시할 공개 코스 이미지가 없을 때 사용하는 경로다. */
    public static final String FALLBACK_IMAGE_URL = "/images/default.png";
    private static final Pattern PRIVATE_DIARY_RESOURCE = Pattern.compile(
            "^/diaries/(?:[0-9]+(?:/.*)?|cover-designs/[0-9]+(?:/.*)?)$");
    private final URI publicSite;

    public CoursePublicMedia(String publicSiteBaseUrl) {
        this.publicSite = parseUri(publicSiteBaseUrl.strip());
    }

    public boolean isPublicImage(String value) {
        URI image = parseUri(value);
        if (image == null || image.getRawQuery() != null || image.getRawFragment() != null) {
            return false;
        }
        String path = image.getRawPath();
        // 브라우저나 서버가 다시 해석할 수 있는 경로 표현은 공개 URL로 내보내지 않는다.
        if (path == null || !path.startsWith("/") || path.endsWith("/") || path.contains("%")
                || path.contains(";") || !path.equals(image.normalize().getRawPath())
                || !PublicImagePaths.isPublic(path)) {
            return false;
        }
        if (!image.isAbsolute()) {
            return value.startsWith("/") && !value.startsWith("//");
        }
        return isPublicOrigin(image);
    }

    String filterContent(String sanitizedHtml, String detailUrl) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return sanitizedHtml;
        }
        // 렌더링된 화면이 아닌 기존 서비스에서 정화한 사용자 본문의 파일 참조를 확인한다.
        var body = Jsoup.parseBodyFragment(sanitizedHtml).body();
        body.ownerDocument().outputSettings().prettyPrint(false);
        boolean changed = false;
        for (var image : body.select("img[src]")) {
            if (!isPublicImage(image.attr("src"))) {
                image.removeAttr("src");
                changed = true;
            }
        }
        for (var link : body.select("a[href]")) {
            if (isPrivateResourceLink(link.attr("href"), detailUrl)) {
                link.removeAttr("href");
                changed = true;
            }
        }
        return changed ? body.html() : sanitizedHtml;
    }

    private boolean isPrivateResourceLink(String value, String detailUrl) {
        URI url = parseUri(value);
        if (url == null) {
            return false;
        }
        URI base = publicSite == null ? URI.create(detailUrl) : publicSite.resolve(detailUrl);
        url = base.resolve(url);
        if (url.getRawAuthority() != null && !isPublicOrigin(url)) {
            return false;
        }
        String path = url.normalize().getPath();
        return path != null && ((path.startsWith("/uploads/") && !isPublicImage(url.toString()))
                || PRIVATE_DIARY_RESOURCE.matcher(path).matches());
    }

    private boolean isPublicOrigin(URI url) {
        return publicSite != null && url.getUserInfo() == null && url.getHost() != null
                && ("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))
                && url.getScheme().equalsIgnoreCase(publicSite.getScheme())
                && url.getHost().equalsIgnoreCase(publicSite.getHost()) && port(url) == port(publicSite);
    }

    private static int port(URI url) {
        return url.getPort() != -1 ? url.getPort() : "https".equalsIgnoreCase(url.getScheme()) ? 443 : 80;
    }

    private static URI parseUri(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
