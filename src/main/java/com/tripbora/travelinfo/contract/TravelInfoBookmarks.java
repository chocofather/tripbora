package com.tripbora.travelinfo.contract;

import java.util.List;
import java.util.Set;

/**
 * 여행정보와 축제가 필요로 하는 북마크 기능의 계약.
 *
 * <p>북마크 데이터는 커뮤니티 도메인이 소유하고, 커뮤니티는 이미 여행정보를 참조한다.
 * 여행정보가 커뮤니티를 거꾸로 참조하지 않게 하려고 인터페이스를 여기에 두고 커뮤니티가 구현한다.
 */
public interface TravelInfoBookmarks {

    /** @return {@code infoIds} 가운데 회원이 북마크한 글의 번호 */
    Set<Long> findBookmarkedIds(Long userId, List<Long> infoIds);

    boolean isBookmarked(Long userId, Long infoId);

    /**
     * 글 하나에 달린 모든 회원의 북마크를 지운다.
     *
     * <p>북마크에는 글을 가리키는 외래 키가 없다. 글이 사라진 뒤에 북마크만 남지 않도록
     * 글을 잠그고 삭제하는 트랜잭션 안에서만 실행하며, 그 밖에서 호출하면 거절한다.
     */
    void deleteAllForInfo(Long infoId);
}
