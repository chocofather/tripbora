package com.tripbora.service.destination;

import com.tripbora.model.Bookmark;
import com.tripbora.model.BookmarkTargetType;
import com.tripbora.repository.bookmark.BookmarkMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class DestinationBookmarkService {

    private final BookmarkMapper bookmarkMapper;

    private static final String TARGET_TYPE = BookmarkTargetType.DESTINATION.name();

    // 찜 여부 확인
    public boolean isBookmarked(Long userId, Long destinationId) {
        return bookmarkMapper.findByUserAndTarget(userId, TARGET_TYPE, destinationId) != null;
    }

    /** 화면에 표시하는 여행지들에 대한 회원의 북마크를 한 번에 조회한다. */
    public Set<Long> findBookmarkedDestinationIds(Long userId, List<Long> destinationIds) {
        return userId == null || destinationIds.isEmpty()
                ? Set.of()
                : bookmarkMapper.findBookmarkedTargetIds(userId, TARGET_TYPE, destinationIds);
    }

    // 찜 토글 (찜 → 찜취소 / 없으면 추가)
    @Transactional
    public boolean toggleBookmark(Long userId, Long destinationId) {
        if (isBookmarked(userId, destinationId)) {
            bookmarkMapper.delete(userId, TARGET_TYPE, destinationId);
            return false; // 찜 해제
        } else {
            Bookmark bookmark = new Bookmark();
            bookmark.setUserId(userId);
            bookmark.setTargetType(BookmarkTargetType.DESTINATION);
            bookmark.setTargetId(destinationId);
            bookmark.setCreatedAt(new Timestamp(System.currentTimeMillis()));
            bookmarkMapper.insert(bookmark);
            return true; // 찜 추가
        }
    }

    //  여행지별 찜한 사람 수
    public int getBookmarkCount(Long destinationId) {
        return bookmarkMapper.countByTarget(TARGET_TYPE, destinationId);
    }

    @Transactional
    public void removeBookmark(Long userId, Long destinationId) {
        bookmarkMapper.delete(userId, TARGET_TYPE, destinationId);
    }

    /** 관리자 삭제 트랜잭션에서 대상 여행지를 찜한 모든 회원의 북마크를 제거한다. */
    public void deleteAllForDestination(Long destinationId) {
        bookmarkMapper.deleteByTarget(TARGET_TYPE, destinationId);
    }
}
