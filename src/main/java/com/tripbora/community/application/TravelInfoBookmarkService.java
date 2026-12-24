package com.tripbora.community.application;

import com.tripbora.model.BookmarkTargetType;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.travelinfo.contract.TravelInfoBookmarks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * 여행정보·축제 글의 북마크 조회와 삭제.
 *
 * <p>회원의 북마크 추가·해제를 맡는 {@code ContentBookmarkService}는 여행정보 서비스에 의존한다.
 * 그쪽에 합치면 빈이 서로를 요구하게 되므로 Mapper만 쓰는 별도 구현으로 둔다.
 */
@Service
@RequiredArgsConstructor
public class TravelInfoBookmarkService implements TravelInfoBookmarks {
    private static final String TARGET_TYPE = BookmarkTargetType.TRAVEL_INFO.name();

    private final BookmarkMapper bookmarkMapper;

    @Override
    public Set<Long> findBookmarkedIds(Long userId, List<Long> infoIds) {
        return bookmarkMapper.findBookmarkedTargetIds(userId, TARGET_TYPE, infoIds);
    }

    @Override
    public boolean isBookmarked(Long userId, Long infoId) {
        return bookmarkMapper.findByUserAndTarget(userId, TARGET_TYPE, infoId) != null;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllForInfo(Long infoId) {
        bookmarkMapper.deleteByTarget(TARGET_TYPE, infoId);
    }
}
