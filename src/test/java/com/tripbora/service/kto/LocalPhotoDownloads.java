package com.tripbora.service.kto;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;

/** 다른 공급자의 흐름 테스트가 실제 다운로드 서비스를 로컬 모의 서버에 연결해 쓰게 한다. */
public final class LocalPhotoDownloads {
    /** 모의 사진보다 조금 큰 저장 한도. */
    private static final long MAX_BYTES = 10 * 1024;

    private LocalPhotoDownloads() {
    }

    /**
     * 주소·형식·크기 검증과 파일 저장은 운영 코드 그대로다. 검증을 마친 주소의 호스트만 로컬 서버로 바꾼다.
     *
     * @param requested 검증을 통과해 실제로 요청한 원래 주소를 받는다
     */
    public static KtoPhotoDownloadService commons(Path uploads, String server, Consumer<URI> requested) {
        return create(uploads, server, requested);
    }

    /** {@link #commons}와 같은 방식으로 Pixabay 주소를 로컬 서버에 연결한다. */
    public static KtoPhotoDownloadService pixabay(Path uploads, String server, Consumer<URI> requested) {
        return create(uploads, server, requested);
    }

    /** 축제 사진은 저장 폴더와 서비스가 따로 있다. 연결 방식과 저장 한도는 {@link #commons}와 같다. */
    public static KtoFestivalImageDownloadService festivals(Path uploads, String server, Consumer<URI> requested) {
        return new KtoFestivalImageDownloadService(new KtoPhotoUrlValidator(LocalPhotoDownloads::publicAddress),
                transport(server, requested), uploads, MAX_BYTES);
    }

    /** 공급자마다 허용 주소만 다르므로 검증기는 모두 연결해 둔다. */
    private static KtoPhotoDownloadService create(Path uploads, String server, Consumer<URI> requested) {
        KtoPhotoHttpTransport local = transport(server, requested);
        KtoPhotoUrlValidator.HostResolver publicAddress = LocalPhotoDownloads::publicAddress;
        return new KtoPhotoDownloadService(new KtoPhotoUrlValidator(publicAddress), local,
                KtoPhotoUrlValidator.wikimediaCommons(publicAddress), local,
                KtoPhotoUrlValidator.pixabay(publicAddress), local, uploads, MAX_BYTES);
    }

    private static KtoPhotoHttpTransport transport(String server, Consumer<URI> requested) {
        var http = new JdkKtoPhotoHttpTransport(Duration.ofSeconds(5), Duration.ofSeconds(10));
        return uri -> {
            requested.accept(uri);
            return http.get(URI.create(server + uri.getRawPath()));
        };
    }

    private static InetAddress[] publicAddress(String host) throws UnknownHostException {
        return new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 203, 0, 113, 10})};
    }
}
