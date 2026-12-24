package com.tripbora.community.application;

import com.tripbora.model.Bookmark;
import com.tripbora.repository.bookmark.BookmarkMapper;
import com.tripbora.travelinfo.contract.TravelInfoBookmarks;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TravelInfoBookmarkServiceTest {
    private static final Long USER_ID = 7L;
    private final BookmarkMapper mapper = mock(BookmarkMapper.class);
    private final TravelInfoBookmarks bookmarks = new TravelInfoBookmarkService(mapper);

    /** 번호가 같은 여행지·게시글·코스의 북마크와 섞이지 않게 항상 여행정보 유형으로만 조회한다. */
    @Test
    void lookupsAreLimitedToTravelInfoBookmarks() {
        when(mapper.findBookmarkedTargetIds(USER_ID, "TRAVEL_INFO", List.of(10L, 20L))).thenReturn(Set.of(20L));
        when(mapper.findByUserAndTarget(USER_ID, "TRAVEL_INFO", 20L)).thenReturn(new Bookmark());

        assertThat(bookmarks.findBookmarkedIds(USER_ID, List.of(10L, 20L))).containsExactly(20L);
        assertThat(bookmarks.isBookmarked(USER_ID, 20L)).isTrue();
        assertThat(bookmarks.isBookmarked(USER_ID, 10L)).isFalse();
    }

    @Test
    void deletionIsLimitedToOneTravelInfo() {
        bookmarks.deleteAllForInfo(10L);

        verify(mapper).deleteByTarget("TRAVEL_INFO", 10L);
        verifyNoMoreInteractions(mapper);
    }

    /** 글을 잠근 삭제 트랜잭션 없이는 북마크만 따로 지우지 못한다. */
    @Test
    void deletionIsRefusedOutsideTheCallersTransaction() {
        var dataSource = mock(DataSource.class);
        var factory = new ProxyFactory(bookmarks);
        factory.addAdvice(new TransactionInterceptor(
                (TransactionManager) new DataSourceTransactionManager(dataSource),
                new AnnotationTransactionAttributeSource()));
        var proxy = (TravelInfoBookmarks) factory.getProxy();

        assertThatThrownBy(() -> proxy.deleteAllForInfo(10L)).isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(mapper, dataSource);
    }
}
