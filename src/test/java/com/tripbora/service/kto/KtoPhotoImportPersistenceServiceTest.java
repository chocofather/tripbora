package com.tripbora.service.kto;

import com.tripbora.dto.DestinationForm;
import com.tripbora.model.DestinationImage;
import com.tripbora.service.destination.DestinationImageService;
import com.tripbora.service.destination.DestinationSavePersistenceService;
import com.tripbora.service.destination.DestinationService;
import com.tripbora.service.destination.DuplicateTourApiDestinationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KtoPhotoImportPersistenceServiceTest {

    @Mock private DestinationImageService destinationImageService;
    @Mock private DestinationService destinationService;
    @Mock private DestinationSavePersistenceService catalogPersistenceService;
    @Captor private ArgumentCaptor<List<DestinationImage>> imagesCaptor;

    private KtoPhotoImportPersistenceService service;

    @BeforeEach
    void setUp() {
        service = new KtoPhotoImportPersistenceService(
                destinationImageService, destinationService, catalogPersistenceService);
    }

    @Test
    void persistsPreparedPhotosThroughDestinationImageServiceWithServerMetadata() {
        Timestamp checkedAt = Timestamp.from(Instant.parse("2026-08-21T03:04:05Z"));
        PreparedKtoPhoto first = new PreparedKtoPhoto(
                "/uploads/destinations/11111111-1111-4111-8111-111111111111.jpg",
                "https://tong.visitkorea.or.kr/cms2/website/10/validated-a.jpg",
                "content-a", "경복궁 봄", "촬영자 A", false, checkedAt);
        PreparedKtoPhoto second = new PreparedKtoPhoto(
                "/uploads/destinations/22222222-2222-4222-8222-222222222222.png",
                "https://tong.visitkorea.or.kr/cms2/website/20/validated-b.png",
                "content-b", "경복궁 야경", "촬영자 B", true, checkedAt);

        service.persistPhotos(10L, List.of(first, second));

        verify(destinationImageService, times(2)).saveImages(eq(10L), imagesCaptor.capture());
        List<DestinationImage> savedImages = imagesCaptor.getAllValues().stream()
                .flatMap(List::stream)
                .toList();
        assertThat(savedImages)
                .extracting(
                        DestinationImage::getDestinationId,
                        DestinationImage::getImageUrl,
                        DestinationImage::getSourceImageUrl,
                        DestinationImage::getExternalContentId,
                        DestinationImage::getSourceTitle,
                        DestinationImage::getPhotographer,
                        DestinationImage::getIsMain)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                10L, first.localImageUrl(), first.sourceImageUrl(),
                                "content-a", "경복궁 봄", "촬영자 A", false),
                        org.assertj.core.groups.Tuple.tuple(
                                10L, second.localImageUrl(), second.sourceImageUrl(),
                                "content-b", "경복궁 야경", "촬영자 B", true));
        assertThat(savedImages)
                .allSatisfy(image -> {
                    assertThat(image.getSourceType()).isEqualTo("KTO_PHOTO_GALLERY");
                    assertThat(image.getSourceName()).isEqualTo("한국관광공사");
                    assertThat(image.getLicenseType()).isEqualTo("KOGL_TYPE_1");
                    assertThat(image.getIsSlide()).isFalse();
                    assertThat(image.getOrderIndex()).isNull();
                });
    }

    /** DB 저장 중 실패하면 몇 번째 사진인지 알리고, 원래 예외를 cause 로 넘겨 트랜잭션이 롤백되게 한다. */
    @Test
    void persistFailureIdentifiesTheFailedPhoto() {
        Timestamp checkedAt = Timestamp.from(Instant.parse("2026-08-21T03:04:05Z"));
        PreparedKtoPhoto first = new PreparedKtoPhoto(
                "/uploads/destinations/11111111-1111-4111-8111-111111111111.jpg",
                "https://tong.visitkorea.or.kr/cms2/website/10/validated-a.jpg",
                "content-a", "경복궁 봄", "촬영자 A", false, checkedAt);
        PreparedKtoPhoto second = new PreparedKtoPhoto(
                "/uploads/destinations/22222222-2222-4222-8222-222222222222.png",
                "https://tong.visitkorea.or.kr/cms2/website/20/validated-b.png",
                "content-b", "경복궁 야경", "촬영자 B", true, checkedAt);
        RuntimeException dbFailure = new DataIntegrityViolationException("insert failed",
                new java.sql.SQLException("Incorrect string value for column 'photographer'"));
        doNothing().doThrow(dbFailure).when(destinationImageService).saveImages(eq(10L), anyList());

        assertThatThrownBy(() -> service.persistPhotos(10L, List.of(first, second)))
                .isInstanceOfSatisfying(KtoPhotoItemFailureException.class, failure -> {
                    assertThat(failure.position()).isEqualTo(2);
                    assertThat(failure.externalContentId()).isEqualTo("content-b");
                    assertThat(failure.imageUrl()).isEqualTo(second.sourceImageUrl());
                    assertThat(failure.stage()).isEqualTo(KtoPhotoItemFailureException.Stage.PERSIST);
                    assertThat(failure.reason()).isEqualTo("DB 저장 실패(SQLException)");
                })
                .hasCause(dbFailure);
    }

    @Test
    void emptyPreparedPhotosDoNotCallDestinationImageService() {
        service.persistPhotos(10L, List.of());
        service.persistPhotos(10L, null);

        verify(destinationImageService, never()).saveImages(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void persistenceBoundaryIsTransactional() throws Exception {
        Method method = KtoPhotoImportPersistenceService.class
                .getMethod("persistPhotos", Long.class, List.class);

        assertThat(method.getAnnotation(Transactional.class)).isNotNull();
    }

    @Test
    void registerUsesGeneratedDestinationIdForPreparedKtoPhotos() {
        DestinationForm form = new DestinationForm();
        when(catalogPersistenceService.registerDestination(form, 7L, null)).thenReturn(42L);

        assertThat(service.registerDestination(form, 7L, List.of(prepared()))).isEqualTo(42L);

        InOrder order = inOrder(catalogPersistenceService, destinationImageService);
        // 화면 폼 등록은 외부 contentId 없이(ADMIN 출처로) 저장한다.
        order.verify(catalogPersistenceService).registerDestination(form, 7L, null);
        order.verify(destinationImageService).saveImages(eq(42L), imagesCaptor.capture());
        assertThat(imagesCaptor.getValue()).extracting(DestinationImage::getExternalContentId)
                .containsExactly("content-1");
    }

    @Test
    void registerWithoutKtoStillUsesTheSameTransactionalMethod() {
        DestinationForm form = new DestinationForm();
        when(catalogPersistenceService.registerDestination(form, 7L, null)).thenReturn(42L);

        assertThat(service.registerDestination(form, 7L, List.of())).isEqualTo(42L);

        verifyNoInteractions(destinationImageService);
    }

    @Test
    void aTourApiDuplicateFoundByTheCatalogStopsBeforeAnyPhotoIsSaved() {
        DestinationForm form = new DestinationForm();
        var duplicate = new DuplicateTourApiDestinationException("126508");
        when(catalogPersistenceService.registerDestination(form, 7L, "126508")).thenThrow(duplicate);

        assertThatThrownBy(() -> service.registerDestination(form, 7L, "126508", List.of(prepared())))
                .isSameAs(duplicate);

        verifyNoInteractions(destinationImageService);
    }

    @Test
    void tourApiRegisterSavesPhotosForTheDestinationWithTheExternalContentId() {
        DestinationForm form = new DestinationForm();
        when(catalogPersistenceService.registerDestination(form, 7L, "126508")).thenReturn(42L);

        assertThat(service.registerDestination(form, 7L, "126508", List.of(prepared()))).isEqualTo(42L);

        verify(destinationImageService).saveImages(eq(42L), anyList());
    }

    @Test
    void tourApiPhotoSaveFailurePropagatesFromTheTransactionBoundary() {
        DestinationForm form = new DestinationForm();
        var failure = new IllegalStateException("image insert failed");
        when(catalogPersistenceService.registerDestination(form, 7L, "126508")).thenReturn(42L);
        doThrow(failure).when(destinationImageService).saveImages(eq(42L), anyList());

        assertThatThrownBy(() -> service.registerDestination(form, 7L, "126508", List.of(prepared())))
                .isInstanceOf(KtoPhotoItemFailureException.class).hasCause(failure);
    }

    @Test
    void updatePersistsKtoPhotosForTheServerPathDestinationId() {
        DestinationForm form = new DestinationForm();

        service.updateDestination(9L, form, List.of(prepared()));

        InOrder order = inOrder(destinationService, destinationImageService);
        order.verify(destinationService).updateDestination(9L, form);
        order.verify(destinationImageService).saveImages(eq(9L), anyList());
    }

    /** 여행지 저장 서비스에는 트랜잭션 선언이 없으므로 이 진입점들이 여행지와 사진을 한 번에 묶는다. */
    @Test
    void createAndUpdatePersistenceBoundariesArePublicTransactionalMethods() throws Exception {
        for (Method boundary : List.of(
                KtoPhotoImportPersistenceService.class.getMethod(
                        "registerDestination", DestinationForm.class, Long.class, List.class),
                KtoPhotoImportPersistenceService.class.getMethod(
                        "registerDestination", DestinationForm.class, Long.class, String.class, List.class),
                KtoPhotoImportPersistenceService.class.getMethod(
                        "updateDestination", Long.class, DestinationForm.class, List.class))) {
            Transactional transactional = boundary.getAnnotation(Transactional.class);
            assertThat(transactional).as(boundary.toString()).isNotNull();
            assertThat(transactional.propagation()).isEqualTo(Propagation.REQUIRED);
        }
    }

    private static PreparedKtoPhoto prepared() {
        return new PreparedKtoPhoto(
                "/uploads/destinations/11111111-1111-4111-8111-111111111111.jpg",
                "https://tong.visitkorea.or.kr/cms2/website/10/source.jpg",
                "content-1", "경복궁", "촬영자", false, Timestamp.from(Instant.parse("2026-08-21T03:04:05Z")));
    }
}
