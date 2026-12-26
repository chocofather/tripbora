package com.tripbora.service.travelinfo;

import com.tripbora.dto.FestivalCreateForm;
import com.tripbora.model.FestivalInfo;
import com.tripbora.model.InfoCategory;
import com.tripbora.model.InfoPeriod;
import com.tripbora.model.TravelInfo;
import com.tripbora.model.TravelInfoContentType;
import com.tripbora.model.TravelInfoScope;
import com.tripbora.repository.category.InfoCategoryMapper;
import com.tripbora.repository.travelinfo.FestivalInfoMapper;
import com.tripbora.repository.travelinfo.TravelInfoMapper;
import com.tripbora.service.category.InfoCategoryService;
import com.tripbora.service.post.PostContentSanitizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FestivalRegistrationServiceTest {
    @Test
    void previewValidationRejectsOverlongForeignTitleAndFestivalAddressBeforeAnyImageWork() {
        FestivalCreateForm form = validForm();
        allowFestivalCategory();
        var title = form.getTranslations().stream().filter(slot -> "en".equals(slot.getLanguageCode())).findFirst().orElseThrow();
        title.setTitle("x".repeat(256));
        assertThatThrownBy(() -> service.validateForCreate(form, 7L)).isInstanceOf(FestivalValidationException.class);
        title.setTitle("English festival");
        form.getFestivalInfoTranslations().stream().filter(slot -> "en".equals(slot.getLanguageCode()))
                .findFirst().orElseThrow().setAddress("x".repeat(501));
        assertThatThrownBy(() -> service.validateForCreate(form, 7L)).isInstanceOf(FestivalValidationException.class);
        verifyNoInteractions(travelInfoMapper);
    }

    @Mock
    private TravelInfoMapper travelInfoMapper;
    @Mock
    private FestivalInfoMapper festivalInfoMapper;
    @Mock
    private InfoCategoryMapper infoCategoryMapper;
    @Mock
    private TravelInfoService travelInfoService;
    @Mock
    private FestivalInfoService festivalInfoService;

    private FestivalRegistrationService service;

    @BeforeEach
    void setUp() {
        service = new FestivalRegistrationService(
                travelInfoMapper, festivalInfoMapper, new InfoCategoryService(infoCategoryMapper), new PostContentSanitizer(),
                travelInfoService, festivalInfoService);
    }

    @Test
    void preflightChecksLengthsWithoutImageOrPersistenceSideEffects() {
        allowFestivalCategory();
        FestivalCreateForm form = validForm();
        form.setKtoFestivalContentId("12345");
        service.validateForCreate(form, 7L);
        verify(festivalInfoMapper).countOccurrence("KTO_TOURAPI", "12345", 2026);
        form.setAddress("a".repeat(501));
        assertThatThrownBy(() -> service.validateForCreate(form, 7L))
                .isInstanceOf(FestivalValidationException.class);
        verifyNoInteractions(travelInfoMapper);
        verify(festivalInfoMapper, never()).insert(any());
    }

    /** 사진을 준비하지 않은 공급자의 축제가 직접 입력 경로로 조용히 저장되면 안 된다. */
    @Test
    void manualRegistrationRefusesAProviderFestivalInsteadOfDroppingItsImages() {
        allowFestivalCategory();
        FestivalCreateForm form = validForm();
        form.setKtoFestivalContentId("12345");

        assertThatThrownBy(() -> service.create(form, 7L)).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(travelInfoMapper);
        verify(festivalInfoMapper, never()).insert(any());
    }

    @Test
    void manualRegistrationStoresThreeTablesWithFestivalAndAdminSourceFixedByServer() {
        allowFestivalCategory();
        generateTravelInfoId(41L);
        when(travelInfoMapper.insertPeriod(any())).thenReturn(1);
        when(festivalInfoMapper.insert(any())).thenReturn(1);
        FestivalCreateForm form = validForm();

        assertThat(service.create(form, 7L).festivalId()).isEqualTo(41L);

        ArgumentCaptor<TravelInfo> travelInfoCaptor = ArgumentCaptor.forClass(TravelInfo.class);
        ArgumentCaptor<InfoPeriod> periodCaptor = ArgumentCaptor.forClass(InfoPeriod.class);
        ArgumentCaptor<FestivalInfo> festivalInfoCaptor = ArgumentCaptor.forClass(FestivalInfo.class);
        InOrder order = inOrder(travelInfoMapper, festivalInfoMapper);
        order.verify(travelInfoMapper).insertTravelInfo(travelInfoCaptor.capture());
        order.verify(travelInfoMapper).insertPeriod(periodCaptor.capture());
        order.verify(festivalInfoMapper).insert(festivalInfoCaptor.capture());

        assertThat(travelInfoCaptor.getValue()).satisfies(info -> {
            assertThat(info.getTitle()).isEqualTo("서울 빛 축제");
            assertThat(info.getContent()).isEqualTo("<p>행사 소개</p>");
            assertThat(info.getScope()).isEqualTo(TravelInfoScope.DOMESTIC);
            assertThat(info.getContentType()).isEqualTo(TravelInfoContentType.FESTIVAL);
            assertThat(info.getCategoryId()).isEqualTo(5L);
            assertThat(info.getViews()).isZero();
            assertThat(info.getUserId()).isEqualTo(7L);
        });
        assertThat(periodCaptor.getValue()).satisfies(period -> {
            assertThat(period.getInfoId()).isEqualTo(41L);
            assertThat(period.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 1));
            assertThat(period.getEndDate()).isEqualTo(LocalDate.of(2026, 12, 31));
        });
        assertThat(festivalInfoCaptor.getValue()).satisfies(info -> {
            assertThat(info.getInfoId()).isEqualTo(41L);
            assertThat(info.getEventPlace()).isEqualTo("광화문광장");
            assertThat(info.getSourceType()).isEqualTo("ADMIN");
            assertThat(info.getExternalContentId()).isNull();
        });
    }

    @Test
    void everyRegistrationStoresTheEventYearTakenFromTheStartDate() {
        FestivalCreateForm form = validForm();
        allowFestivalCategory();
        generateTravelInfoId(44L);
        when(travelInfoMapper.insertPeriod(any())).thenReturn(1);
        when(festivalInfoMapper.insert(any())).thenReturn(1);

        service.create(form, 7L);

        ArgumentCaptor<FestivalInfo> captor = ArgumentCaptor.forClass(FestivalInfo.class);
        verify(festivalInfoMapper).insert(captor.capture());
        // ADMIN 등록도 개최연도를 갖는다. contentId 가 없으니 중복 조회는 하지 않는다.
        assertThat(captor.getValue().getEventYear()).isEqualTo(2026);
        assertThat(captor.getValue().getSourceType()).isEqualTo("ADMIN");
        assertThat(captor.getValue().getExternalContentId()).isNull();
        verify(festivalInfoMapper, never()).countOccurrence(any(), any(), any());
    }

    @Test
    void validatesFestivalCategoryRequiredFieldsAndDateOrderBeforeInsert() {
        FestivalCreateForm form = validForm();
        form.setTitle("   ");
        assertFieldError(form, "title");

        form = validForm();
        form.setScope(null);
        assertFieldError(form, "scope");

        form = validForm();
        form.setStartDate(null);
        assertFieldError(form, "startDate");

        form = validForm();
        form.setEndDate(LocalDate.of(2026, 11, 30));
        assertFieldError(form, "endDate");

        form = validForm();
        InfoCategory general = festivalCategory();
        general.setContentType(TravelInfoContentType.GENERAL);
        when(infoCategoryMapper.findById(5L)).thenReturn(general);
        assertFieldError(form, "categoryId");

        verifyNoInteractions(travelInfoMapper);
    }

    @Test
    void mapperFailureBetweenTravelInfoAndFestivalInfoRollsBackTransaction() {
        allowFestivalCategory();
        generateTravelInfoId(41L);
        when(travelInfoMapper.insertPeriod(any())).thenThrow(new IllegalStateException("period failure"));
        RecordingTransactionManager transactionManager = new RecordingTransactionManager();
        FestivalRegistrationService transactionalService = transactionalProxy(service, transactionManager);

        assertThatThrownBy(() -> transactionalService.create(validForm(), 7L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("period failure");

        assertThat(transactionManager.rolledBack).isTrue();
        assertThat(transactionManager.committed).isFalse();
        verify(festivalInfoMapper, never()).insert(any());
    }

    private void assertFieldError(FestivalCreateForm form, String field) {
        assertThatThrownBy(() -> service.create(form, 7L))
                .isInstanceOfSatisfying(FestivalValidationException.class,
                        exception -> assertThat(exception.getField()).isEqualTo(field));
    }

    private FestivalRegistrationService transactionalProxy(FestivalRegistrationService target,
                                                              RecordingTransactionManager transactionManager) {
        TransactionInterceptor interceptor = new TransactionInterceptor(
                transactionManager, new AnnotationTransactionAttributeSource());
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.addAdvice(interceptor);
        return (FestivalRegistrationService) proxyFactory.getProxy();
    }

    private void allowFestivalCategory() {
        when(infoCategoryMapper.findById(5L)).thenReturn(festivalCategory());
    }

    private InfoCategory festivalCategory() {
        InfoCategory category = new InfoCategory();
        category.setId(5L);
        category.setName("축제");
        category.setContentType(TravelInfoContentType.FESTIVAL);
        category.setIsVisible(true);
        return category;
    }

    private void generateTravelInfoId(Long id) {
        doAnswer(invocation -> {
            invocation.getArgument(0, TravelInfo.class).setId(id);
            return 1;
        }).when(travelInfoMapper).insertTravelInfo(any());
    }

    private FestivalCreateForm validForm() {
        FestivalCreateForm form = new FestivalCreateForm();
        form.setTitle("서울 빛 축제");
        form.setContent("<p>행사 소개</p>");
        form.setScope(TravelInfoScope.DOMESTIC);
        form.setCategoryId(5L);
        form.setStartDate(LocalDate.of(2026, 12, 1));
        form.setEndDate(LocalDate.of(2026, 12, 31));
        form.setEventPlace("광화문광장");
        form.setAddress("서울 종로구");
        return form;
    }

    private static class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private boolean committed;
        private boolean rolledBack;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            committed = true;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rolledBack = true;
        }
    }
}
