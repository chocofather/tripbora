package com.tripbora.diary.contract;

import com.tripbora.repository.diary.DiaryCoverDesignMapper;
import com.tripbora.repository.diary.DiaryMapper;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemberDiaryCleanupTest {
    private static final Long USER_ID = 7L;
    private final DiaryMapper diaryMapper = mock(DiaryMapper.class);
    private final DiaryCoverDesignMapper designMapper = mock(DiaryCoverDesignMapper.class);
    private final MemberDiaryCleanup cleanup = new MemberDiaryCleanup(diaryMapper, designMapper);

    /** 중복 제거와 허용 경로 판정은 파기 서비스가 하므로 조회한 값을 그대로 넘긴다. */
    @Test
    void diaryImagesComeBeforeCoverDesignImagesWithoutFiltering() {
        when(diaryMapper.findDiaryImageUrlsByUserId(USER_ID))
                .thenReturn(List.of("/uploads/diary-covers/b.jpg", "/uploads/diary-pages/a.jpg"));
        when(designMapper.findCoverDesignImageUrlsByUserId(USER_ID))
                .thenReturn(List.of("/uploads/diary-pages/a.jpg", "/uploads/diary-cover-designs/c.jpg"));

        assertThat(cleanup.findUploadedImageUrls(USER_ID)).containsExactly(
                "/uploads/diary-covers/b.jpg", "/uploads/diary-pages/a.jpg",
                "/uploads/diary-pages/a.jpg", "/uploads/diary-cover-designs/c.jpg");
    }

    @Test
    void diariesAreDeletedBeforeCoverDesigns() {
        cleanup.deleteAll(USER_ID);

        var order = inOrder(diaryMapper, designMapper);
        order.verify(diaryMapper).deleteAllByUserId(USER_ID);
        order.verify(designMapper).deleteAllByUserId(USER_ID);
        order.verifyNoMoreInteractions();
    }

    /** 회원 행을 잠근 파기 트랜잭션 없이는 조회와 삭제 모두 시작하지 않는다. */
    @Test
    void nothingRunsOutsideTheCallersTransaction() {
        var dataSource = mock(DataSource.class);
        var factory = new ProxyFactory(cleanup);
        factory.addAdvice(new TransactionInterceptor(
                (TransactionManager) new DataSourceTransactionManager(dataSource),
                new AnnotationTransactionAttributeSource()));
        var proxy = (MemberDiaryCleanup) factory.getProxy();

        assertThatThrownBy(() -> proxy.findUploadedImageUrls(USER_ID))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> proxy.deleteAll(USER_ID))
                .isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(diaryMapper, designMapper, dataSource);
    }
}
