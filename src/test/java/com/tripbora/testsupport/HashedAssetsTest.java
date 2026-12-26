package com.tripbora.testsupport;

import org.junit.jupiter.api.Test;
import org.springframework.util.DigestUtils;

import static com.tripbora.testsupport.HashedAssets.logicalAssets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HashedAssetsTest {

    @Test
    void theHashOfTheCurrentFileIsRemovedAndEverythingElseIsKept() throws Exception {
        String hash;
        try (var file = getClass().getResourceAsStream("/static/js/menu.js")) {
            hash = DigestUtils.md5DigestAsHex(file);
        }

        assertThat(logicalAssets("<script src=\"/js/menu-" + hash + ".js\"></script><a href=\"/js-guide\">$1</a>"))
                .isEqualTo("<script src=\"/js/menu.js\"></script><a href=\"/js-guide\">$1</a>");
        // 업로드 파일처럼 정적 폴더 밖의 이름은 건드리지 않는다.
        String upload = "/uploads/posts/photo-" + hash + ".jpg";
        assertThat(logicalAssets(upload)).isEqualTo(upload);
    }

    @Test
    void aHashThatDoesNotMatchTheFileFails() {
        assertThatThrownBy(() -> logicalAssets("/js/menu-" + "0".repeat(32) + ".js"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("/js/menu-");
    }

    @Test
    void aHashedAddressWithoutAFileFails() {
        assertThatThrownBy(() -> logicalAssets("/css/removed-" + "0".repeat(32) + ".css"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("/css/removed.css");
    }
}
