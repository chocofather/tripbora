package com.tripbora.service.file;

import java.net.URI;
import java.util.Arrays;

/**
 * API 응답에 내보낼 이미지 주소의 공통 검사.
 *
 * <p>사이트 안의 주소는 {@link PublicImagePaths}의 공개 경로만, 외부 주소는 비공개 파일을 가리키지 않는 http(s)만
 * 허용한다. 주소를 고쳐서 내보내지 않으며, 조건에 맞지 않으면 응답에서 뺀다.
 *
 * <p>코스({@code CoursePublicMedia})와 일기 꾸미기 요소({@code DiaryView})는 허용 범위가 달라 이 검사를 쓰지 않는다.
 * 한쪽에만 필요한 조건은 여기에 넣지 말고 그 응답에 둔다.
 */
public final class PublicImageUrls {

    private PublicImageUrls() {
    }

    /** 내보내도 되는 주소면 받은 값 그대로, 아니면 {@code null}을 돌려준다. */
    public static String publicOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        String path = uri.getPath();
        if (path == null || isAmbiguous(path)) return null;
        boolean allowed = uri.isAbsolute()
                ? isWebAddress(uri) && !isPrivatePath(path)
                : uri.getRawAuthority() == null && PublicImagePaths.isPublic(path);
        return allowed ? value : null;
    }

    /** 일기 화면이나 공개 목록에 없는 업로드 폴더를 가리키는 경로인지 확인한다. */
    public static boolean isPrivatePath(String path) {
        return path.startsWith("/diaries/") || (path.startsWith("/uploads/") && !PublicImagePaths.isPublic(path));
    }

    /** 브라우저나 서버가 다시 해석하면 다른 파일을 가리킬 수 있는 경로. 한 번 디코딩한 값으로 확인한다. */
    private static boolean isAmbiguous(String path) {
        return path.startsWith("//") || path.contains("\\") || path.contains("%") || path.contains(";")
                || Arrays.stream(path.split("/")).anyMatch(part -> part.equals(".") || part.equals(".."));
    }

    private static boolean isWebAddress(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && uri.getUserInfo() == null;
    }
}
