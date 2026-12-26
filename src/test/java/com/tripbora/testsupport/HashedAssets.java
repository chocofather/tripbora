package com.tripbora.testsupport;

import org.hamcrest.CoreMatchers;
import org.hamcrest.FeatureMatcher;
import org.springframework.util.DigestUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 렌더링된 화면의 내용 해시 주소를 원래 경로로 되돌린다.
 *
 * <p>화면은 {@code /js/menu.js}를 {@code /js/menu-<해시>.js}로 내보낸다. 원래 경로로 확인하는 테스트는
 * 이 이름과 맞지 않아 실패하고, 경로가 없어야 한다는 단언은 언제나 통과해 버린다. 되돌리기 전에
 * 파일이 실제로 있고 해시가 그 내용과 같은지 확인하므로, 깨진 자산 주소도 함께 잡는다.
 */
public final class HashedAssets {

    // WebConfig 가 내용 해시를 붙이는 폴더와 같다.
    private static final Pattern HASHED =
            Pattern.compile("(/(?:css|js|images|fonts)/[\\w./-]+?)-([0-9a-f]{32})(\\.\\w+)");

    private HashedAssets() {}

    public static String logicalAssets(String html) {
        return HASHED.matcher(html).replaceAll(asset -> {
            String path = asset.group(1) + asset.group(3);
            String current = contentHash(path);
            if (!current.equals(asset.group(2))) {
                throw new AssertionError("해시가 현재 파일과 다릅니다: " + asset.group() + ", 현재 해시 " + current);
            }
            return Matcher.quoteReplacement(path);
        });
    }

    /** {@code content().string(...)}에 쓴다. 해시 주소를 되돌린 화면에 경로가 있는지 본다. */
    public static org.hamcrest.Matcher<String> containsAsset(String path) {
        return new FeatureMatcher<>(CoreMatchers.containsString(path), "자산 주소를 되돌린 화면", "화면") {
            @Override
            protected String featureValueOf(String html) {
                return logicalAssets(html);
            }
        };
    }

    private static String contentHash(String path) {
        try (InputStream resource = HashedAssets.class.getResourceAsStream("/static" + path)) {
            if (resource == null) throw new AssertionError("정적 파일이 없습니다: " + path);
            return DigestUtils.md5DigestAsHex(resource);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
