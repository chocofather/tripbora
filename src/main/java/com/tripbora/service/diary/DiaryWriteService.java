package com.tripbora.service.diary;

import com.tripbora.model.Diary;
import com.tripbora.model.DiaryCoverElement;
import com.tripbora.model.DiaryCoverPhotoStyle;
import com.tripbora.model.DiaryElement;
import com.tripbora.model.DiaryPage;
import com.tripbora.service.file.DiaryPrivatePhotoStorage;
import com.tripbora.service.file.UnsupportedImageFormatException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 기존 MVC와 v1이 일기·페이지 저장과 비공개 파일 정리 순서를 공유한다. */
@Service
@Slf4j
@RequiredArgsConstructor
public class DiaryWriteService {
    private static final String COVER_IMAGE_DIRECTORY = DiaryPrivatePhotoStorage.COVER_DIRECTORY;
    private static final String PAGE_IMAGE_DIRECTORY = DiaryPrivatePhotoStorage.PAGE_DIRECTORY;
    private static final String PHOTO_ELEMENT_TYPE = "PHOTO";
    private static final String CUSTOM_COVER_SELECTION = "CUSTOM";
    private static final BigDecimal PHOTO_WIDTH = new BigDecimal("0.34000");
    private static final BigDecimal PHOTO_OFFSET_X_STEP = new BigDecimal("0.04000");
    private static final BigDecimal PHOTO_OFFSET_Y_STEP = DiaryPageGeometry.fromLegacyVertical(PHOTO_OFFSET_X_STEP);
    private static final int PHOTO_OFFSET_CYCLE = 5;

    private final DiaryService diaryService;
    private final DiaryCoverDesignService diaryCoverDesignService;
    private final DiaryCoverService diaryCoverService;
    private final DiaryPageService diaryPageService;
    private final DiaryElementService diaryElementService;
    private final DiaryPrivatePhotoStorage diaryPrivatePhotoStorage;

    public Diary create(Long userId, Diary diaryForm, MultipartFile coverImage,
                        String coverSelectionType, Long customCoverDesignId) {
        /*
          내 디자인을 고른 경우다.
          그때는 대표 이미지를 쓰지 않는다 — 표지에 들어갈 사진은 디자인이 들고 있다.
          디자인이 내 것인지는 표지 서비스가 확인한다. (요청 값을 그대로 믿지 않는다)
        */
        boolean custom = CUSTOM_COVER_SELECTION.equals(coverSelectionType)
                && customCoverDesignId != null;

        // 이번 요청에서 저장한 대표 이미지만 추적해 실패 시 정리한다.
        String savedCoverImageUrl = null;
        try {
            if (!custom && coverImage != null && !coverImage.isEmpty()) {
                savedCoverImageUrl = diaryPrivatePhotoStorage.save(coverImage, COVER_IMAGE_DIRECTORY);
            }

            // 제목/기간/표지 스타일과 업로드 결과만 사용하고 요청의 다른 값은 신뢰하지 않는다.
            // (표지 스타일 허용 값 확인은 서비스가 한다)
            Diary diary = new Diary();
            diary.setTitle(diaryForm.getTitle());
            diary.setStartDate(diaryForm.getStartDate());
            diary.setEndDate(diaryForm.getEndDate());
            diary.setCoverImageUrl(savedCoverImageUrl);
            diary.setCoverStyle(diaryForm.getCoverStyle());
            // 노트 종류. 고르지 않고 들어온 요청은 서비스가 기본값(CLASSIC)으로 채운다.
            diary.setNotebookType(diaryForm.getNotebookType());

            if (custom) {
                /*
                  커스텀 표지를 지웠을 때 돌아갈 자리를 남겨 둔다.
                  디자인이 쓰던 재질을 cover_style 에 적어 두면 적어도 그 재질의 기본 표지가 된다.
                  대표 이미지는 쓰지 않으므로 비워 둔다.
                */
                diary.setCoverStyle(diaryCoverDesignService
                        .getMyDesign(customCoverDesignId, userId).getBaseCoverStyle());
                diary.setCoverImageUrl(null);
                // 다이어리와 표지를 한 트랜잭션으로 묶는다. (표지가 실패하면 다이어리도 남지 않는다)
                return diaryCoverService.createWithDesign(userId, diary, customCoverDesignId);
            } else {
                return diaryService.create(userId, diary);
            }
        } catch (RuntimeException exception) {
            deleteStoredFile(savedCoverImageUrl);
            throw exception;
        }
    }

    public void update(Long diaryId, Long userId, Diary existing, Diary diaryForm, MultipartFile coverImage,
                       String coverSelectionType, Long customCoverDesignId) {
        /*
          표지를 어떻게 할지는 세 갈래다.
            - 내 디자인을 골랐다        : 그 디자인으로 갈아 끼운다 (없던 다이어리면 새로 입힌다)
            - 내 디자인 쪽이지만 안 골랐다 : 지금 쓰는 커스텀 표지를 그대로 둔다
            - 기본 디자인이다           : 커스텀 표지를 쓰고 있었다면 떼고 기본 표지로 돌아간다
        */
        boolean hasCustomCover = diaryCoverService.findMyCover(diaryId, userId).isPresent();
        boolean customChosen = CUSTOM_COVER_SELECTION.equals(coverSelectionType)
                && customCoverDesignId != null;
        boolean keepCustom = CUSTOM_COVER_SELECTION.equals(coverSelectionType)
                && customCoverDesignId == null && hasCustomCover;
        boolean custom = customChosen || keepCustom;

        // 이번 요청에서 새로 저장한 표지만 추적한다.
        String savedCoverImageUrl = null;
        // 갈아 끼우기 전에 쓰던 커스텀 표지의 요소. DB 가 바뀐 뒤에 사진 파일을 정리한다.
        List<DiaryCoverElement> removedElements = List.of();
        try {
            requirePagesInsidePeriod(diaryId, userId, diaryForm.getStartDate(), diaryForm.getEndDate());
            // 커스텀 표지를 쓰는 동안에는 대표 이미지를 쓰지 않으므로 저장조차 하지 않는다.
            if (!custom && coverImage != null && !coverImage.isEmpty()) {
                savedCoverImageUrl = diaryPrivatePhotoStorage.save(coverImage, COVER_IMAGE_DIRECTORY);
            }

            Diary diary = new Diary();
            diary.setTitle(diaryForm.getTitle());
            diary.setStartDate(diaryForm.getStartDate());
            diary.setEndDate(diaryForm.getEndDate());
            // 새 표지를 고르지 않았으면 기존 표지를 그대로 둔다.
            diary.setCoverImageUrl(savedCoverImageUrl != null
                    ? savedCoverImageUrl : existing.getCoverImageUrl());
            // 표지 스타일은 고른 값을 쓰고, 값이 없으면 지금 쓰던 스타일을 유지한다.
            diary.setCoverStyle(diaryForm.getCoverStyle() != null && !diaryForm.getCoverStyle().isBlank()
                    ? diaryForm.getCoverStyle() : existing.getCoverStyle());
            // 노트 종류도 같은 방식이다. 값이 오지 않으면 지금 쓰던 종류를 그대로 둔다.
            diary.setNotebookType(diaryForm.getNotebookType() != null && !diaryForm.getNotebookType().isBlank()
                    ? diaryForm.getNotebookType() : existing.getNotebookType());

            if (customChosen) {
                /*
                  커스텀 표지를 지웠을 때 돌아갈 자리를 남겨 둔다. (새 여행일기 때와 같은 규칙)
                  대표 이미지는 쓰지 않으므로 비워 두고, 쓰던 파일은 아래에서 정리한다.
                */
                diary.setCoverStyle(diaryCoverDesignService
                        .getMyDesign(customCoverDesignId, userId).getBaseCoverStyle());
                diary.setCoverImageUrl(null);
                removedElements = diaryCoverService.updateWithDesign(
                        diaryId, userId, diary, customCoverDesignId);
            } else if (hasCustomCover && !keepCustom) {
                // 기본 표지로 돌아간다. 쓰고 있던 커스텀 표지를 함께 떼어 낸다.
                removedElements = diaryCoverService.updateWithPreset(diaryId, userId, diary);
            } else {
                if (keepCustom) {
                    // 표지는 손대지 않는다. 제목·기간·노트 종류만 고친다.
                    diary.setCoverImageUrl(existing.getCoverImageUrl());
                    diary.setCoverStyle(existing.getCoverStyle());
                }
                // 커스텀 표지를 쓰지 않는 다이어리는 예전 그대로 정보만 고친다.
                diaryService.update(diaryId, userId, diary);
            }
        } catch (RuntimeException exception) {
            deleteStoredFile(savedCoverImageUrl);
            throw exception;
        }

        // DB 수정이 끝난 뒤에 예전 표지 파일을 정리한다.
        if (savedCoverImageUrl != null || customChosen) {
            deleteStoredFile(existing.getCoverImageUrl());
        }
        // 떼어 낸 표지의 사진만 지운다. 스티커는 공용 asset 이라 어떤 경우에도 지우지 않는다.
        removedElements.stream()
                .filter(element -> PHOTO_ELEMENT_TYPE.equals(element.getElementType()))
                .forEach(element -> deleteStoredFile(element.getImageUrl()));
    }

    public void deleteDiary(Long diaryId, Long userId) {
        Diary diary = diaryService.getMyDiary(diaryId, userId);

        // 삭제 전에 정리할 파일 경로를 모두 확보한다.
        List<String> imageUrls = new ArrayList<>();
        if (diary.getCoverImageUrl() != null) {
            imageUrls.add(diary.getCoverImageUrl());
        }
        for (DiaryPage page : diaryPageService.getPages(diaryId, userId)) {
            diaryElementService.getElements(diaryId, page.getId(), userId).stream()
                    .filter(element -> PHOTO_ELEMENT_TYPE.equals(element.getElementType()))
                    .map(DiaryElement::getImageUrl)
                    .forEach(imageUrls::add);
        }
        if (diaryCoverService.findMyCover(diaryId, userId).isPresent()) {
            diaryCoverService.getElements(diaryId, userId).stream()
                    .filter(element -> PHOTO_ELEMENT_TYPE.equals(element.getElementType())
                            && element.getLibraryPhotoAssetId() == null)
                    .map(DiaryCoverElement::getImageUrl)
                    .filter(url -> url != null && url.startsWith("/uploads/" + DiaryPrivatePhotoStorage.COVER_ELEMENT_DIRECTORY + "/"))
                    .forEach(imageUrls::add);
        }

        diaryService.delete(diaryId, userId);

        // DB 삭제가 끝난 뒤 파일을 정리한다. (정리 실패는 요청을 깨뜨리지 않는다)
        imageUrls.forEach(this::deleteStoredFile);
    }

    public void deletePage(Long diaryId, Long pageId, Long userId) {
        var photoImageUrls = diaryElementService.getElements(diaryId, pageId, userId).stream()
                .filter(element -> PHOTO_ELEMENT_TYPE.equals(element.getElementType()))
                .map(DiaryElement::getImageUrl).toList();
        diaryPageService.delete(diaryId, pageId, userId);
        photoImageUrls.forEach(this::deleteStoredFile);
    }

    public record PhotoUpload(List<DiaryElement> elements, ResponseStatusException error) {}

    /** 여러 장 중 실패하면 그 장만 정리하며 앞서 커밋된 요소는 유지한다. */
    public PhotoUpload addPhotos(Long diaryId, Long pageId, Long userId, List<MultipartFile> images, String photoStyle) {
        List<MultipartFile> chosen = images == null ? List.of() : images.stream()
                .filter(file -> file != null && !file.isEmpty())
                .toList();
        if (chosen.isEmpty()) {
            return new PhotoUpload(List.of(), new ResponseStatusException(HttpStatus.BAD_REQUEST, "사진을 선택해 주세요."));
        }

        /*
          한 번에 여러 장을 고를 수 있다. 사진 한 장이 요소 한 행이다.
          한 장이라도 실패하면 그 장에서 방금 저장한 파일만 지우고, 앞서 성공한 장은 그대로 둔다.
          (표지 사진 등록과 같은 정책이다)
        */
        List<DiaryElement> added = new ArrayList<>();
        for (MultipartFile image : chosen) {
            // 이번 장에서 저장한 파일만 추적해 실패 시 정리한다.
            String savedImageUrl = null;
            try {
                savedImageUrl = diaryPrivatePhotoStorage.save(image, PAGE_IMAGE_DIRECTORY);

                DiaryElement element = new DiaryElement();
                element.setElementType(PHOTO_ELEMENT_TYPE);
                element.setImageUrl(savedImageUrl);
                // 아는 값인지는 서비스가 확인한다. (비어 있으면 그대로 비워 둔다)
                element.setPhotoStyle(photoStyle);
                /*
                  두 모습 모두 상자 비율이 원본 사진과 맞아야 잘리지 않는다.
                  일반 사진은 상자가 곧 사진이고, 폴라로이드는 흰 프레임 안쪽이 사진 자리다.
                  가로 사진에는 가로 상자가 되도록 원본 비율에서 크기를 구한다.
                  (표지 디자인도 같은 셈을 쓰고, 다른 것은 캔버스 비율뿐이다)
                */
                double photoRatio = DiaryPhotoFrame.ratioOf(image);
                BigDecimal[] size =
                        DiaryCoverPhotoStyle.FULL.getCode().equals(photoStyle)
                                ? DiaryPhotoFrame.fullSize(photoRatio,
                                        DiaryPhotoFrame.PAGE_CANVAS_ASPECT, PHOTO_WIDTH)
                                : DiaryPhotoFrame.polaroidSize(photoRatio,
                                        DiaryPhotoFrame.PAGE_CANVAS_ASPECT, PHOTO_WIDTH);
                element.setWidth(size[0]);
                element.setHeight(size[1]);
                /*
                  첫 장은 예전처럼 기본 자리에 놓고, 함께 고른 나머지만 조금씩 어긋나게 둔다.
                  (여러 장이 정확히 겹쳐 한 장처럼 보이지 않게 하려는 것뿐이다)
                */
                if (!added.isEmpty()) {
                    BigDecimal offsetX = PHOTO_OFFSET_X_STEP
                            .multiply(BigDecimal.valueOf(added.size() % PHOTO_OFFSET_CYCLE));
                    BigDecimal offsetY = PHOTO_OFFSET_Y_STEP
                            .multiply(BigDecimal.valueOf(added.size() % PHOTO_OFFSET_CYCLE));
                    element.setPositionX(offsetX);
                    element.setPositionY(offsetY);
                }
                added.add(diaryElementService.create(diaryId, pageId, userId, element));
            } catch (ResponseStatusException exception) {
                deleteStoredFile(savedImageUrl);
                return new PhotoUpload(added, exception);
            } catch (UnsupportedImageFormatException exception) {
                // 실제 사진이 아니면 저장하지 않고 편집 화면에 안내만 남긴다. (앞서 붙은 사진은 그대로)
                return new PhotoUpload(added, new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage()));
            } catch (RuntimeException exception) {
                deleteStoredFile(savedImageUrl);
                throw exception;
            }
        }
        return new PhotoUpload(added, null);
    }

    /** 여행 기간을 줄일 때 기존 페이지가 밖으로 밀려나지 않는지 확인한다. */
    private void requirePagesInsidePeriod(Long diaryId, Long userId,
                                          LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            return; // 필수값 검증은 서비스가 담당한다.
        }
        boolean hasOutsidePage = diaryPageService.getPages(diaryId, userId).stream()
                .anyMatch(page -> page.getPageDate().isBefore(startDate)
                        || page.getPageDate().isAfter(endDate));
        if (hasOutsidePage) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "여행 기간 밖으로 밀려나는 페이지가 있어 기간을 바꿀 수 없습니다.");
        }
    }


    private void deleteStoredFile(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) return;
        try {
            diaryPrivatePhotoStorage.delete(imageUrl);
        } catch (RuntimeException error) {
            log.warn("여행일기 비공개 파일 정리 실패: {}", error.getClass().getSimpleName());
        }
    }
}
