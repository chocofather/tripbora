package com.tripbora.service.file;

import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;

/** 정해진 차례의 읽기에서 앞부분만 내주고 끊기는 업로드. 그 전의 읽기는 끝까지 성공한다. */
class InterruptedUpload extends MockMultipartFile {

    private final byte[] content;
    private final int failingRead;
    private final int bytesBeforeFailure;
    private int reads;

    InterruptedUpload(String originalName, String contentType, byte[] content,
                      int failingRead, int bytesBeforeFailure) {
        super("image", originalName, contentType, content);
        this.content = content;
        this.failingRead = failingRead;
        this.bytesBeforeFailure = bytesBeforeFailure;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        if (++reads != failingRead) {
            return super.getInputStream();
        }
        return new SequenceInputStream(new ByteArrayInputStream(content, 0, bytesBeforeFailure),
                new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("connection lost");
                    }
                });
    }

    int reads() {
        return reads;
    }
}
