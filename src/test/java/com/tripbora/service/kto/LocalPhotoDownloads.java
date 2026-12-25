package com.tripbora.service.kto;

import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;

/** 다른 공급자의 흐름 테스트가 실제 다운로드 서비스를 로컬 모의 서버에 연결해 쓰게 한다. */
public final class LocalPhotoDownloads {
    private LocalPhotoDownloads() {
    }

    /**
     * 주소·형식·크기 검증과 파일 저장은 운영 코드 그대로다. 검증을 마친 주소의 호스트만 로컬 서버로 바꾼다.
     *
     * @param requested 검증을 통과해 실제로 요청한 원래 주소를 받는다
     */
    public static KtoPhotoDownloadService commons(Path uploads, String server, Consumer<URI> requested) {
        var http = new JdkKtoPhotoHttpTransport(Duration.ofSeconds(5), Duration.ofSeconds(10));
        KtoPhotoHttpTransport local = uri -> {
            requested.accept(uri);
            return http.get(URI.create(server + uri.getRawPath()));
        };
        KtoPhotoUrlValidator.HostResolver publicAddress = host -> new InetAddress[]{
                InetAddress.getByAddress(new byte[]{(byte) 203, 0, 113, 10})};
        return new KtoPhotoDownloadService(new KtoPhotoUrlValidator(publicAddress), local,
                KtoPhotoUrlValidator.wikimediaCommons(publicAddress), local, uploads, 10 * 1024);
    }
}
