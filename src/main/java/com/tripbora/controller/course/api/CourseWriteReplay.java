package com.tripbora.controller.course.api;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** 같은 회원 세션의 재전송이 쓰기 트랜잭션을 다시 호출하지 않도록 한다. */
final class CourseWriteReplay {
    static final String KEY_HEADER = "Idempotency-Key";
    private static final String SESSION_ATTRIBUTE = CourseWriteReplay.class.getName();
    private static final int MAX_KEYS_PER_SESSION = 128;
    private static final Pattern KEY = Pattern.compile("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}");

    record Signature(String method, Long courseId, String payloadHash) {}
    private record MemberKey(Long actor, UUID key) {}

    static UUID requireKey(java.util.List<String> headers) {
        if (headers.size() != 1 || !KEY.matcher(headers.get(0)).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key에 UUID 한 개를 보내 주세요.");
        }
        return UUID.fromString(headers.get(0));
    }

    Long execute(HttpSession session, Long actor, UUID key, Signature signature, Supplier<Long> action) {
        Ledger ledger = ledger(session);
        MemberKey memberKey = new MemberKey(actor, key);
        Entry entry;
        synchronized (ledger) {
            Entry previous = ledger.entries.get(memberKey);
            if (previous != null) {
                if (previous.completed && previous.signature.equals(signature)) return previous.id;
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이 키의 요청을 다시 실행할 수 없습니다.");
            }
            if (ledger.entries.size() >= MAX_KEYS_PER_SESSION) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "현재 세션의 쓰기 요청 한도에 도달했습니다.");
            }
            entry = new Entry(signature);
            ledger.entries.put(memberKey, entry);
        }

        Long id;
        try {
            id = action.get();
        } catch (ResponseStatusException error) {
            // 검증 또는 접근 거부는 서비스가 롤백한다. 커밋 결과가 불확실한 시스템 실패는 키를 잠근다.
            if (error.getStatusCode() == HttpStatus.BAD_REQUEST || error.getStatusCode() == HttpStatus.FORBIDDEN
                    || error.getStatusCode() == HttpStatus.NOT_FOUND) {
                synchronized (ledger) {
                    ledger.entries.remove(memberKey);
                }
            }
            throw error;
        }
        synchronized (ledger) {
            entry.id = id;
            entry.completed = true;
        }
        return id;
    }

    private synchronized Ledger ledger(HttpSession session) {
        var existing = (Ledger) session.getAttribute(SESSION_ATTRIBUTE);
        if (existing != null) return existing;
        var ledger = new Ledger();
        session.setAttribute(SESSION_ATTRIBUTE, ledger);
        return ledger;
    }

    private static final class Ledger {
        private final Map<MemberKey, Entry> entries = new HashMap<>();
    }

    private static final class Entry {
        private final Signature signature;
        private boolean completed;
        private Long id;

        private Entry(Signature signature) {
            this.signature = signature;
        }
    }
}
