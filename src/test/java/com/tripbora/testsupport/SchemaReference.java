package com.tripbora.testsupport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 스키마 레퍼런스에서 테이블 정의 하나를 꺼낸다.
 *
 * <p>레퍼런스는 mysqldump 결과라 뜻이 같은 정의도 길게 적힌다. 정보가 사라지지 않는 두 가지만 짧은 표기로 맞춘다.
 * <ul>
 *   <li>테이블 기본값과 똑같은 컬럼의 문자셋·정렬 표기는 뺀다. 테이블 기본값과 다르면 그대로 남는다.</li>
 *   <li>MySQL이 생략해 적는 TEXT 계열의 {@code DEFAULT NULL}을 채운다. {@code NOT NULL}이면 그대로 둔다.</li>
 * </ul>
 */
public final class SchemaReference {

    private static final Path REFERENCE = Path.of("docs/db/tripbora_schema_reference.md");
    private static final Pattern TABLE_DEFAULT =
            Pattern.compile("\\) ENGINE=InnoDB DEFAULT CHARSET=(\\w+)(?: COLLATE=(\\w+))?;$");
    private static final Pattern NULLABLE_TEXT =
            Pattern.compile("(?m)^(  `\\w+` (?:tiny|medium|long)?text),$");

    private SchemaReference() {
    }

    /** {@code CREATE TABLE}부터 {@code ENGINE} 줄까지. 정의가 없거나 둘 이상이면 실패한다. */
    public static String table(String name) throws IOException {
        return normalize(Files.readString(REFERENCE, StandardCharsets.UTF_8).replace("\r\n", "\n"), name);
    }

    static String normalize(String reference, String name) {
        String start = "CREATE TABLE `" + name + "` (";
        int from = reference.indexOf(start);
        if (from < 0 || reference.indexOf(start, from + 1) >= 0) {
            throw new AssertionError("테이블 정의가 정확히 하나여야 한다: " + name);
        }
        int options = reference.indexOf("\n) ENGINE=", from);
        int end = reference.indexOf('\n', options + 1);
        String ddl = reference.substring(from, end < 0 ? reference.length() : end);
        Matcher defaults = TABLE_DEFAULT.matcher(ddl);
        if (options < 0 || !defaults.find()) {
            throw new AssertionError("테이블 옵션을 읽을 수 없다: " + name);
        }
        if (defaults.group(2) != null) {
            ddl = ddl.replace(" CHARACTER SET " + defaults.group(1) + " COLLATE " + defaults.group(2), "");
        }
        return NULLABLE_TEXT.matcher(ddl).replaceAll("$1 DEFAULT NULL,");
    }
}
