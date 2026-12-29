package com.tripbora.service.file;

/**
 * WebP 의 RIFF/VP8 구조 검사.
 *
 * <p>표준 ImageIO 에 WebP reader 가 없어 실제로 펼쳐 볼 수 없다. 대신 파일 전체의 청크 구조를 따라가며
 * 읽을 수 있는 VP8/VP8L 프레임이 있는지 본다. 일반 이미지와 스티커 업로드가 같은 기준을 쓴다.
 */
final class WebpStructure {

    private WebpStructure() {
    }

    /** RIFF 크기가 실제 길이와 같고, 끝까지 온전한 청크 안에 읽을 수 있는 프레임이 있는지. */
    static boolean isValid(byte[] data) {
        return data.length >= 20
                && readLittleEndian(data, 4, 4) + 8L == data.length
                && containsValidFrame(data, 12, data.length, true);
    }

    /**
     * 구조를 이미 검사한 WEBP 의 캔버스 크기. VP8X 가 있으면 그 캔버스, 없으면 첫 VP8 / VP8L 프레임 크기다.
     *
     * @return {@code {가로, 세로}}. 찾지 못하면 null
     */
    static int[] dimensions(byte[] data) {
        int offset = 12;
        while (offset + 8 <= data.length) {
            int chunkSize = (int) readLittleEndian(data, offset + 4, 4);
            int payload = offset + 8;
            if (payload + chunkSize > data.length) {
                return null;
            }
            if (matchesFourCc(data, offset, 'V', 'P', '8', 'X') && chunkSize >= 10) {
                return new int[]{(int) readLittleEndian(data, payload + 4, 3) + 1,
                        (int) readLittleEndian(data, payload + 7, 3) + 1};
            }
            if (matchesFourCc(data, offset, 'V', 'P', '8', ' ') && chunkSize >= 10) {
                return new int[]{(int) readLittleEndian(data, payload + 6, 2) & 0x3fff,
                        (int) readLittleEndian(data, payload + 8, 2) & 0x3fff};
            }
            if (matchesFourCc(data, offset, 'V', 'P', '8', 'L') && chunkSize >= 5) {
                int bits = (int) readLittleEndian(data, payload + 1, 4);
                return new int[]{(bits & 0x3fff) + 1, ((bits >> 14) & 0x3fff) + 1};
            }
            offset = payload + chunkSize + (chunkSize & 1);
        }
        return null;
    }

    private static boolean containsValidFrame(byte[] data, int start, int end, boolean allowAnimationFrame) {
        int offset = start;
        boolean validFrame = false;
        while (offset < end) {
            if (end - offset < 8) return false;
            long chunkSizeValue = readLittleEndian(data, offset + 4, 4);
            if (chunkSizeValue > Integer.MAX_VALUE) return false;
            int chunkSize = (int) chunkSizeValue;
            int payloadStart = offset + 8;
            long chunkEndValue = (long) payloadStart + chunkSize;
            long paddedEndValue = chunkEndValue + (chunkSize & 1);
            if (chunkEndValue > end || paddedEndValue > end) return false;
            int chunkEnd = (int) chunkEndValue;

            if (matchesFourCc(data, offset, 'V', 'P', '8', ' ')) {
                validFrame |= isValidVp8Frame(data, payloadStart, chunkSize);
            } else if (matchesFourCc(data, offset, 'V', 'P', '8', 'L')) {
                validFrame |= isValidVp8lFrame(data, payloadStart, chunkSize);
            } else if (matchesFourCc(data, offset, 'V', 'P', '8', 'X')) {
                if (!isValidVp8xHeader(data, payloadStart, chunkSize)) return false;
            } else if (matchesFourCc(data, offset, 'A', 'N', 'M', 'F')) {
                if (!allowAnimationFrame || chunkSize < 16) return false;
                validFrame |= containsValidFrame(data, payloadStart + 16, chunkEnd, false);
            }
            offset = (int) paddedEndValue;
        }
        return offset == end && validFrame;
    }

    private static boolean isValidVp8Frame(byte[] data, int start, int size) {
        if (size < 10) return false;
        if (unsigned(data[start + 3]) != 0x9d
                || unsigned(data[start + 4]) != 0x01
                || unsigned(data[start + 5]) != 0x2a) {
            return false;
        }
        int width = (int) readLittleEndian(data, start + 6, 2) & 0x3fff;
        int height = (int) readLittleEndian(data, start + 8, 2) & 0x3fff;
        return width > 0 && height > 0;
    }

    private static boolean isValidVp8lFrame(byte[] data, int start, int size) {
        if (size < 5 || unsigned(data[start]) != 0x2f) return false;
        int dimensionsAndVersion = (int) readLittleEndian(data, start + 1, 4);
        int width = (dimensionsAndVersion & 0x3fff) + 1;
        int height = ((dimensionsAndVersion >> 14) & 0x3fff) + 1;
        int version = (dimensionsAndVersion >> 29) & 0x7;
        return width > 0 && height > 0 && version == 0;
    }

    private static boolean isValidVp8xHeader(byte[] data, int start, int size) {
        if (size != 10) return false;
        int width = (int) readLittleEndian(data, start + 4, 3) + 1;
        int height = (int) readLittleEndian(data, start + 7, 3) + 1;
        return width > 0 && height > 0;
    }

    private static boolean matchesFourCc(byte[] data, int offset, char a, char b, char c, char d) {
        return data[offset] == a && data[offset + 1] == b
                && data[offset + 2] == c && data[offset + 3] == d;
    }

    private static long readLittleEndian(byte[] data, int offset, int length) {
        long value = 0;
        for (int index = 0; index < length; index++) {
            value |= (long) unsigned(data[offset + index]) << (8 * index);
        }
        return value;
    }

    private static int unsigned(byte value) {
        return value & 0xff;
    }
}
