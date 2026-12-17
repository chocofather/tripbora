package com.tripbora.controller.diary;

import com.tripbora.dto.DiaryListItemDto;
import com.tripbora.dto.DiaryListPageDto;
import com.tripbora.dto.DiarySort;
import com.tripbora.model.Diary;
import com.tripbora.model.DiaryCover;
import com.tripbora.model.DiaryCoverDesign;
import com.tripbora.model.DiaryCoverPhotoStyle;
import com.tripbora.model.DiaryCoverStyle;
import com.tripbora.model.DiaryNotebookType;
import com.tripbora.model.DiaryElement;
import com.tripbora.model.DiaryNoteStyle;
import com.tripbora.model.DiarySticker;
import com.tripbora.model.DiaryStickerKind;
import com.tripbora.model.DiaryPage;
import com.tripbora.security.CustomUserDetails;
import com.tripbora.service.diary.DiaryCoverDesignElementService;
import com.tripbora.service.diary.DiaryCoverDesignService;
import com.tripbora.service.diary.DiaryCoverService;
import com.tripbora.service.diary.DiaryElementService;
import com.tripbora.service.diary.DiaryLabelFontCatalog;
import com.tripbora.service.diary.DiaryNoteCatalog;
import com.tripbora.config.DiaryPinLockedAdvice;
import com.tripbora.service.diary.DiaryPageGeometry;
import com.tripbora.service.diary.DiaryPageService;
import com.tripbora.service.diary.DiaryPinSession;
import jakarta.servlet.http.HttpSession;
import com.tripbora.service.diary.DiaryService;
import com.tripbora.service.diary.DiaryWriteService;
import com.tripbora.service.diary.DiaryStickerCatalog;
import com.tripbora.service.file.DiaryPrivatePhotoStorage;
import com.tripbora.service.file.UnsupportedImageFormatException;
import com.tripbora.service.holiday.HolidayService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Controller
@RequiredArgsConstructor
@RequestMapping("/diaries")
public class DiaryController {

    /** 한 번에 펼쳐 보여주는 페이지 수 (좌/우 두 장) */
    private static final int SPREAD_SIZE = 2;
    private static final String PHOTO_ELEMENT_TYPE = "PHOTO";
    private static final String STICKER_ELEMENT_TYPE = "STICKER";
    /** 스티커를 처음 붙이는 자리/크기. 종이 가운데 부근에서 조금씩 어긋나게 놓는다. */
    private static final BigDecimal STICKER_SIZE = new BigDecimal("0.18000");
    private static final BigDecimal STICKER_HEIGHT =
            DiaryPageGeometry.fromLegacyVertical(STICKER_SIZE);
    /** 마스킹테이프는 처음부터 띠 모양으로 놓는다. (길이 ↔ 두께를 따로 조절한다) */
    private static final BigDecimal TAPE_WIDTH = new BigDecimal("0.46000");
    private static final BigDecimal TAPE_HEIGHT = DiaryPageGeometry.fromLegacyVertical(
            new BigDecimal("0.09000"));
    private static final BigDecimal STICKER_CENTER = new BigDecimal("0.41000");
    private static final BigDecimal STICKER_OFFSET_X_STEP = new BigDecimal("0.04000");
    private static final BigDecimal STICKER_OFFSET_Y_STEP = DiaryPageGeometry.fromLegacyVertical(
            STICKER_OFFSET_X_STEP);
    private static final int STICKER_OFFSET_CYCLE = 5;
    private static final String NOTE_ELEMENT_TYPE = "NOTE";
    /*
      라벨/떡메모지를 처음 놓는 크기. 자리는 스티커와 같은 규칙을 그대로 쓴다.

      기존 41:38 화면에서 보이던 픽셀 크기를 A5에서도 유지한다.
      가로값은 그대로 두고 세로값만 내지 좌표 변환 계수로 환산한다.
    */
    private static final BigDecimal LABEL_WIDTH = new BigDecimal("0.30000");
    private static final BigDecimal LABEL_HEIGHT = DiaryPageGeometry.fromLegacyVertical(
            new BigDecimal("0.08000"));
    private static final BigDecimal MEMO_WIDTH = new BigDecimal("0.26000");
    private static final BigDecimal MEMO_HEIGHT = DiaryPageGeometry.fromLegacyVertical(
            new BigDecimal("0.28000"));


    private final DiaryService diaryService;
    private final DiaryWriteService diaryWriteService;
    /** 내 표지 디자인 보관함. 목록/미리보기와 소유권 확인에 쓴다. */
    private final DiaryCoverDesignService diaryCoverDesignService;
    private final DiaryCoverDesignElementService diaryCoverDesignElementService;
    /** 다이어리에 입힌 커스텀 표지. 적용과 목록 렌더링에 쓴다. */
    private final DiaryCoverService diaryCoverService;
    private final DiaryPageService diaryPageService;
    private final DiaryElementService diaryElementService;
    /** 대표 이미지와 페이지 사진은 공개 업로드 폴더가 아니라 이 private 저장소에 둔다. */
    private final DiaryPrivatePhotoStorage diaryPrivatePhotoStorage;
    private final DiaryStickerCatalog diaryStickerCatalog;
    /** 라벨/떡메모지 디자인 허용 목록. 화면이 보낸 값이 아는 것인지 여기서만 확인한다. */
    private final DiaryNoteCatalog diaryNoteCatalog;
    /** 라벨기 글꼴 허용 목록. picker 가 그릴 목록도 여기서 그대로 가져간다. */
    private final DiaryLabelFontCatalog diaryLabelFontCatalog;
    /** 이 세션에서 어떤 다이어리를 풀어 두었는지. (목록이 자물쇠 동작을 가르는 데만 쓴다) */
    private final DiaryPinSession diaryPinSession;
    private final HolidayService holidayService;

    /**
     * 내 여행일기 목록 (본인 다이어리만).
     * q 로 제목/한 줄 메모/본문을 함께 찾고, 12권씩 나눠 보여준다.
     */
    @GetMapping
    public String diaryList(@RequestParam(name = "q", required = false) String keyword,
                            @RequestParam(name = "sort", required = false) String sort,
                            @RequestParam(name = "page", required = false) String page,
                            @RequestParam(name = "locked", required = false) Long lockedDiaryId,
                            @AuthenticationPrincipal CustomUserDetails userDetails,
                            HttpSession session,
                            Model model) {
        DiaryListPageDto diaryPage = diaryService.getMyDiaryPage(
                userDetails.getId(), keyword, DiarySort.of(sort), pageNumber(page));

        addDiaryListAttributes(model, diaryPage, userDetails.getId(), session);
        /*
          주소창으로 잠긴 다이어리를 열다 온 경우다. 그 다이어리의 PIN 입력을 바로 띄우고,
          풀고 나면 원래 열려던 자리로 이어서 간다.
          돌아갈 자리는 주소가 아니라 세션에 한 번만 담아 두었다. (여기서 꺼내 쓰고 지운다)
        */
        model.addAttribute("lockedDiaryId", lockedDiaryId);
        model.addAttribute("pinPendingTarget",
                DiaryPinLockedAdvice.takePendingTarget(session));
        model.addAttribute("pageTitle", "나의 여행일기");
        return "diary/list";
    }

    /**
     * 목록 결과 조각만 돌려준다. (검색/쪽 이동을 화면 새로고침 없이 갈아 끼우는 데 쓴다)
     * 조회 조건·소유권은 위 목록과 완전히 같은 서비스 호출을 그대로 쓴다.
     */
    @GetMapping("/fragment")
    public String diaryListFragment(@RequestParam(name = "q", required = false) String keyword,
                                    @RequestParam(name = "sort", required = false) String sort,
                                    @RequestParam(name = "page", required = false) String page,
                                    @AuthenticationPrincipal CustomUserDetails userDetails,
                                    HttpSession session,
                                    Model model) {
        addDiaryListAttributes(model, diaryService.getMyDiaryPage(
                        userDetails.getId(), keyword, DiarySort.of(sort), pageNumber(page)),
                userDetails.getId(), session);
        return "diary/list :: results";
    }

    /**
     * 월간 달력 보기. 표시 월과 겹치는 본인 다이어리만 읽는다.
     * 달 이동은 주소의 month 로만 오가므로 새로고침/뒤로가기가 그대로 동작한다.
     */
    @GetMapping("/calendar")
    public String diaryCalendar(@RequestParam(name = "month", required = false) String month,
                                @AuthenticationPrincipal CustomUserDetails userDetails,
                                Model model) {
        addCalendarAttributes(model, userDetails.getId(), month);
        model.addAttribute("pageTitle", "나의 여행일기 달력");
        return "diary/calendar";
    }

    /**
     * 달력 조각만 돌려준다. (달 이동을 화면 새로고침 없이 갈아 끼우는 데 쓴다)
     * 조회 조건·소유권·공휴일 조회는 위 달력과 완전히 같은 서비스 호출을 그대로 쓴다.
     */
    @GetMapping("/calendar/fragment")
    public String diaryCalendarFragment(@RequestParam(name = "month", required = false) String month,
                                        @AuthenticationPrincipal CustomUserDetails userDetails,
                                        Model model) {
        addCalendarAttributes(model, userDetails.getId(), month);
        return "diary/calendar :: board";
    }

    private void addCalendarAttributes(Model model, Long userId, String month) {
        YearMonth target = yearMonth(month);

        model.addAttribute("calendar", diaryService.getMyDiaryCalendar(userId, target));
        // 공휴일/절기/잡절은 표시만 하는 값이라 못 불러와도 달력은 그대로 그려진다. (빈 목록)
        model.addAttribute("specialDays", holidayService.findSpecialDays(target));
    }

    /** yyyy-MM 만 받는다. 없거나 형식이 다르면 이번 달로 본다. */
    private YearMonth yearMonth(String month) {
        if (month == null || month.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(month.strip());
        } catch (DateTimeParseException exception) {
            return YearMonth.now();
        }
    }

    /**
     * 목록 카드가 필요한 것들.
     *
     * <p>커스텀 표지를 쓰는 다이어리는 꾸민 그대로 보여 준다. 카드마다 따로 묻지 않도록
     * 이 쪽의 다이어리 번호를 모아 표지를 한 번에 읽고, 그 표지 번호로 요소를 한 번에 읽는다.
     * (표지가 없는 다이어리는 결과에 없고 예전처럼 cover_style + cover_image_url 로 그린다)
     */
    private void addDiaryListAttributes(Model model, DiaryListPageDto diaryPage, Long userId,
                                        HttpSession session) {
        model.addAttribute("diaryList", diaryPage.items());
        model.addAttribute("diaryPage", diaryPage);

        List<Long> diaryIds = diaryPage.items().stream().map(DiaryListItemDto::getId).toList();
        /*
          이 세션에서 이미 푼 다이어리. 자물쇠는 잠금이 걸려 있다는 표시라 그대로 두고,
          누르는 순간 PIN 을 다시 묻지 않을지만 이 값으로 가른다.
          (PIN 해시는 여기까지 오지 않는다 — 잠금 여부는 목록 SQL 이 참/거짓으로 넘긴다)
        */
        model.addAttribute("unlockedDiaryIds", diaryIds.stream()
                .filter(diaryId -> diaryPinSession.isUnlocked(session, diaryId))
                .collect(Collectors.toSet()));
        Map<Long, DiaryCover> covers = diaryCoverService.findCoversByDiary(diaryIds, userId);
        model.addAttribute("coversByDiary", covers);
        model.addAttribute("coverElementsByCover",
                diaryCoverService.findElementsByCover(covers.values()));
        model.addAttribute("stickerRepeats", diaryStickerCatalog.getRepeatsByImageUrl());
    }

    /** 쪽 번호는 1부터. 비어 있거나 숫자가 아니거나 1보다 작으면 첫 쪽으로 본다. */
    private int pageNumber(String page) {
        if (page == null || page.isBlank()) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(page.strip()));
        } catch (NumberFormatException exception) {
            return 1;
        }
    }

    /** 다이어리 한 권 펼쳐보기. 소유권은 서비스에서 확인한다. */
    @GetMapping("/{diaryId:\\d+}")
    public String diaryDetail(@PathVariable Long diaryId,
                              @RequestParam(defaultValue = "0") int spread,
                              @RequestParam(defaultValue = "false") boolean edit,
                              @RequestParam(required = false) Integer page,
                              @AuthenticationPrincipal CustomUserDetails userDetails,
                              Model model) {
        addDetailAttributes(diaryId, spread, edit, page, userDetails.getId(), model);
        if (!edit) {
            addPdfCoverAttributes(diaryId, userDetails.getId(), model);
        }
        return "diary/detail";
    }

    /**
     * 전체 PDF의 첫 장에 쓸 적용 표지. 목록과 같은 일괄 조회와 같은 표지 조각을 재사용한다.
     * 펼침 fragment에는 넣지 않아 페이지를 순회할 때 표지를 반복 조회하지 않는다.
     */
    private void addPdfCoverAttributes(Long diaryId, Long userId, Model model) {
        Map<Long, DiaryCover> covers = diaryCoverService.findCoversByDiary(List.of(diaryId), userId);
        DiaryCover cover = covers.get(diaryId);
        model.addAttribute("pdfCover", cover);
        model.addAttribute("pdfCoverElements", cover == null
                ? List.of()
                : diaryCoverService.findElementsByCover(List.of(cover))
                        .getOrDefault(cover.getId(), List.of()));
    }

    /**
     * 읽기 화면의 펼침 하나만 돌려준다. (이전/다음 이동을 화면 새로고침 없이 갈아 끼우는 데 쓴다)
     * 조회 조건·소유권은 위 상세와 완전히 같은 호출을 그대로 쓴다.
     */
    @GetMapping("/{diaryId:\\d+}/spread")
    public String diarySpreadFragment(@PathVariable Long diaryId,
                                      @RequestParam(defaultValue = "0") int spread,
                                      @AuthenticationPrincipal CustomUserDetails userDetails,
                                      Model model) {
        addDetailAttributes(diaryId, spread, false, null, userDetails.getId(), model);
        return "diary/detail :: readBoard";
    }

    private void addDetailAttributes(Long diaryId,
                                     int spread,
                                     boolean edit,
                                     Integer page,
                                     Long userId,
                                     Model model) {
        Diary diary = diaryService.getMyDiary(diaryId, userId);
        List<DiaryPage> pages = diaryPageService.getPages(diaryId, userId);

        // 한 펼침 = 두 장. 잘못된 spread 값은 오류 대신 유효 범위로 맞춘다.
        int totalSpreads = Math.max(1, (pages.size() + SPREAD_SIZE - 1) / SPREAD_SIZE);
        int currentSpread = Math.min(Math.max(spread, 0), totalSpreads - 1);
        int leftIndex = currentSpread * SPREAD_SIZE;

        DiaryPage leftPage = leftIndex < pages.size() ? pages.get(leftIndex) : null;
        DiaryPage rightPage = leftIndex + 1 < pages.size() ? pages.get(leftIndex + 1) : null;

        model.addAttribute("diary", diary);
        model.addAttribute("diaryPages", pages);
        // 공책 모양은 한 권에 하나다. 읽기/편집/펼침 조각이 모두 같은 값을 쓴다.
        // (컬럼이 생기기 전의 다이어리는 toCssClass 가 일반 노트로 본다)
        model.addAttribute("notebookClass",
                DiaryNotebookType.toCssClass(diary.getNotebookType()));
        model.addAttribute("spiralNotebook",
                DiaryNotebookType.SPIRAL.getCode().equals(diary.getNotebookType()));
        model.addAttribute("leftPage", leftPage);
        model.addAttribute("rightPage", rightPage);
        // 펼쳐 놓은 두 장만 요소를 읽는다. 순서(z_index, id)는 조회 결과를 그대로 쓴다.
        // 편집 모드는 한 장만 그리므로 아래에서 그 장만 따로 읽는다.
        model.addAttribute("leftElements", edit ? List.of() : pageElements(diaryId, leftPage, userId));
        model.addAttribute("rightElements", edit ? List.of() : pageElements(diaryId, rightPage, userId));
        model.addAttribute("currentSpread", currentSpread);
        model.addAttribute("totalSpreads", totalSpreads);
        model.addAttribute("hasPreviousSpread", currentSpread > 0);
        model.addAttribute("hasNextSpread", currentSpread < totalSpreads - 1);
        // 편집 여부는 화면 상태일 뿐이다. 실제 수정 권한은 각 저장 경로에서 다시 확인한다.
        model.addAttribute("editMode", edit);
        // 되풀이해서 그리는 스티커(마스킹테이프)의 조각 경로. 저장된 그림 경로로 다시 찾는다.
        // (읽기/편집 화면이 같은 값을 써서 같은 모습으로 그려진다)
        model.addAttribute("stickerRepeats", diaryStickerCatalog.getRepeatsByImageUrl());
        if (edit) {
            addEditPageAttributes(diaryId, userId, pages, leftPage, rightPage, page, model);
            // 스티커 picker 목록(분류별). 저장 가능한 스티커는 이 목록이 그대로 허용 목록이다.
            model.addAttribute("diaryStickerCategories", diaryStickerCatalog.getCategories());
            // 라벨 / 떡메모지 목록. 스티커와 같이 manifest 가 곧 허용 목록이다.
            model.addAttribute("diaryLabelStyles",
                    diaryNoteCatalog.getStyles(DiaryNoteStyle.CATEGORY_LABEL));
            model.addAttribute("diaryMemoStyles",
                    diaryNoteCatalog.getStyles(DiaryNoteStyle.CATEGORY_MEMO));
            // 색 팔레트. 모양과 다른 축이라 라벨/메모지가 같은 목록을 함께 쓴다.
            model.addAttribute("diaryNoteColors", diaryNoteCatalog.getColors());
            // 라벨기 글꼴 목록. 여기서도 manifest 가 곧 허용 목록이다.
            // (화면이 글꼴 목록을 따로 들지 않도록 서버가 그대로 내려 준다)
            model.addAttribute("diaryLabelFonts", diaryLabelFontCatalog.getFonts());
            // 사진 등록 자리(일반 / 폴라로이드). 목록을 화면에 적지 않고 여기서 넘긴다.
            model.addAttribute("diaryPhotoStyles", DiaryCoverPhotoStyle.values());
        }
        model.addAttribute("pageTitle", diary.getTitle() + " | 나의 여행일기");
    }

    /**
     * 편집 모드는 실제 페이지 한 장만 크게 보여준다.
     * 편집 대상은 요청 값(pageOrder)을 그대로 믿지 않고, 본인 다이어리에서 읽어 온 목록 안에서만 고른다.
     */
    private void addEditPageAttributes(Long diaryId,
                                       Long userId,
                                       List<DiaryPage> pages,
                                       DiaryPage leftPage,
                                       DiaryPage rightPage,
                                       Integer requestedPageOrder,
                                       Model model) {
        int editIndex = -1;
        if (requestedPageOrder != null) {
            for (int i = 0; i < pages.size(); i++) {
                if (requestedPageOrder.equals(pages.get(i).getPageOrder())) {
                    editIndex = i;
                    break;
                }
            }
        }
        if (editIndex < 0) {
            // 요청한 순서가 목록에 없으면 지금 펼친 장(왼쪽 → 오른쪽)으로 되돌린다.
            DiaryPage fallback = leftPage != null ? leftPage : rightPage;
            editIndex = fallback == null ? -1 : pages.indexOf(fallback);
        }

        DiaryPage editPage = editIndex >= 0 ? pages.get(editIndex) : null;
        model.addAttribute("editPage", editPage);
        model.addAttribute("editElements", pageElements(diaryId, editPage, userId));
        model.addAttribute("editPageNumber", editIndex + 1);
        model.addAttribute("hasPreviousPage", editIndex > 0);
        model.addAttribute("hasNextPage", editIndex >= 0 && editIndex < pages.size() - 1);
        model.addAttribute("previousPageOrder",
                editIndex > 0 ? pages.get(editIndex - 1).getPageOrder() : null);
        model.addAttribute("nextPageOrder",
                editIndex >= 0 && editIndex < pages.size() - 1
                        ? pages.get(editIndex + 1).getPageOrder() : null);
        // 편집을 마치면 이 장이 들어 있는 펼침으로 돌아간다. (읽기 모드의 spread 계산과 같은 기준)
        model.addAttribute("editSpread", Math.max(editIndex, 0) / SPREAD_SIZE);
    }

    /** 다이어리 기본정보 수정 화면 */
    @GetMapping("/{diaryId:\\d+}/edit")
    public String editDiaryForm(@PathVariable Long diaryId,
                                @AuthenticationPrincipal CustomUserDetails userDetails,
                                Model model) {
        Long userId = userDetails.getId();
        Diary diary = diaryService.getMyDiary(diaryId, userId);
        model.addAttribute("diaryForm", diary);
        model.addAttribute("diaryId", diaryId);
        model.addAttribute("currentCoverImageUrl", diary.getCoverImageUrl());
        addEditFormCoverAttributes(model, diaryId, userId);
        model.addAttribute("pageTitle", "여행일기 수정");
        return "diary/edit";
    }

    /** 다이어리 기본정보 수정. 소유자와 표지는 요청 값을 그대로 믿지 않는다. */
    @PostMapping("/{diaryId:\\d+}/update")
    public String updateDiary(@PathVariable Long diaryId,
                              @ModelAttribute("diaryForm") Diary diaryForm,
                              BindingResult bindingResult,
                              @RequestParam(value = "coverImage", required = false)
                              MultipartFile coverImage,
                              @RequestParam(required = false) String coverSelectionType,
                              @RequestParam(required = false) Long customCoverDesignId,
                              @AuthenticationPrincipal CustomUserDetails userDetails,
                              Model model) {
        Long userId = userDetails.getId();
        Diary existing = diaryService.getMyDiary(diaryId, userId);
        if (bindingResult.hasErrors()) {
            return renderEditForm(model, diaryId, existing, "여행 기간을 올바르게 입력해 주세요.");
        }

        try {
            diaryWriteService.update(diaryId, userId, existing, diaryForm, coverImage,
                    coverSelectionType, customCoverDesignId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()
                    && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
                return renderEditForm(model, diaryId, diaryForm, exception.getReason());
            }
            throw exception;
        } catch (UnsupportedImageFormatException exception) {
            return renderEditForm(model, diaryId, diaryForm, exception.getMessage());
        }

        // 다이어리 설정은 목록의 ⋯ 메뉴에서 들어오므로 저장 뒤에도 목록으로 돌아간다.
        return "redirect:/diaries";
    }

    /** 다이어리 삭제. 페이지/요소 행은 FK CASCADE 로 지워지므로 실제 파일만 따로 정리한다. */
    @PostMapping("/{diaryId:\\d+}/delete")
    public String deleteDiary(@PathVariable Long diaryId,
                              @AuthenticationPrincipal CustomUserDetails userDetails,
                              RedirectAttributes redirectAttributes) {
        Long userId = userDetails.getId();
        diaryWriteService.deleteDiary(diaryId, userId);
        redirectAttributes.addFlashAttribute("diaryMessage", "여행일기가 삭제되었습니다.");
        return "redirect:/diaries";
    }

    /** 입력값을 그대로 둔 채 오류 메시지와 함께 수정 화면을 다시 보여준다. */
    private String renderEditForm(Model model, Long diaryId, Diary diaryForm, String errorMessage) {
        model.addAttribute("diaryForm", diaryForm);
        model.addAttribute("diaryId", diaryId);
        model.addAttribute("diaryError", errorMessage);
        addEditFormCoverAttributes(model, diaryId, currentUserId());
        model.addAttribute("pageTitle", "여행일기 수정");
        return "diary/edit";
    }

    /**
     * 수정 화면이 표지를 고르는 데 필요한 것들.
     *
     * <p>기본 표지 8종과 함께, 내가 저장해 둔 표지 디자인을 완성된 모습으로 보여 준다.
     * (작성 화면과 같은 조회 경로를 쓴다 — 요소는 디자인마다 따로 묻지 않고 한 번에 읽는다)
     *
     * <p>지금 커스텀 표지를 쓰고 있는지만 함께 내려 준다. 그 값으로 화면이 '내 디자인' 쪽을
     * 열어 두고, 대표 이미지 자리를 접는다. 어느 저장 디자인에서 왔는지는 남겨 두지 않으므로
     * (독립 복사본이다) 저장 디자인 하나를 골라 둔 것처럼 보이게 하지 않는다.
     * 그래서 아무것도 고르지 않고 저장하면 지금 표지가 그대로 남는다.
     */
    private void addEditFormCoverAttributes(Model model, Long diaryId, Long userId) {
        model.addAttribute("coverStyles", DiaryCoverStyle.values());
        model.addAttribute("notebookTypes", DiaryNotebookType.values());

        List<DiaryCoverDesign> designs = diaryCoverDesignService.getMyDesigns(userId);
        model.addAttribute("coverDesigns", designs);
        model.addAttribute("coverElementsByDesign", diaryCoverDesignElementService
                .getElementsByDesign(designs.stream().map(DiaryCoverDesign::getId).toList(), userId));

        model.addAttribute("currentCover",
                diaryCoverService.findMyCover(diaryId, userId).orElse(null));
        model.addAttribute("stickerRepeats", diaryStickerCatalog.getRepeatsByImageUrl());
    }

    /** 페이지 날짜/배경 수정. 순서(pageOrder)는 기존 값을 그대로 유지한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/update")
    public String updatePage(@PathVariable Long diaryId,
                             @PathVariable Long pageId,
                             @ModelAttribute DiaryPage pageForm,
                             BindingResult bindingResult,
                             @RequestParam(defaultValue = "0") int spread,
                             @RequestParam(required = false) Integer page,
                             @AuthenticationPrincipal CustomUserDetails userDetails,
                             RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("diaryPageError", "페이지 날짜를 올바르게 선택해 주세요.");
            return redirectToEditPage(diaryId, spread, page);
        }

        Long userId = userDetails.getId();
        try {
            DiaryPage existing = diaryPageService.getPage(diaryId, pageId, userId);

            DiaryPage changed = new DiaryPage();
            changed.setPageDate(pageForm.getPageDate());
            changed.setBackgroundType(pageForm.getBackgroundType());
            // 종이색은 비어 있으면 기본 종이색(NULL)이 된다. 형식 확인은 서비스가 한다.
            changed.setPaperColor(pageForm.getPaperColor());
            // 순서는 요청 값을 쓰지 않고 기존 값을 유지한다.
            changed.setPageOrder(existing.getPageOrder());
            diaryPageService.update(diaryId, pageId, userId, changed);
        } catch (ResponseStatusException exception) {
            return redirectWithElementError(exception, diaryId, spread, page, redirectAttributes);
        }
        return redirectToEditPage(diaryId, spread, page);
    }

    /** 페이지 삭제. 요소 행은 FK CASCADE 로 지워지므로 사진 파일만 따로 정리한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/delete")
    public String deletePage(@PathVariable Long diaryId,
                             @PathVariable Long pageId,
                             @RequestParam(defaultValue = "0") int spread,
                             @AuthenticationPrincipal CustomUserDetails userDetails,
                             RedirectAttributes redirectAttributes) {
        Long userId = userDetails.getId();
        try {
            diaryWriteService.deletePage(diaryId, pageId, userId);
        } catch (ResponseStatusException exception) {
            return redirectWithElementError(exception, diaryId, spread, redirectAttributes);
        }
        return redirectToSpread(diaryId, spread);
    }

    /**
     * 본문 자동저장. 종이에 쓴 글은 요소가 아니라 diary_pages.content 에 저장한다.
     * 날짜/배경을 바꾸는 페이지 수정과 섞이지 않도록 경로를 따로 둔다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/content")
    @ResponseBody
    public ResponseEntity<?> savePageContent(@PathVariable Long diaryId,
                                             @PathVariable Long pageId,
                                             @RequestParam(required = false) String content,
                                             @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            // 소유권·페이지 소속 확인과 정리(sanitize)는 서비스가 담당한다.
            diaryPageService.updateContent(diaryId, pageId, userDetails.getId(), content);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()
                    && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "본문을 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.noContent().build();
    }

    /** 날짜 옆 한 줄 메모 자동저장. 본문 저장과 같은 방식으로 값만 받는다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/header")
    @ResponseBody
    public ResponseEntity<?> savePageHeader(@PathVariable Long diaryId,
                                            @PathVariable Long pageId,
                                            @RequestParam(required = false) String pageHeader,
                                            @RequestParam(required = false) String pageHeaderFont,
                                            @RequestParam(defaultValue = "false") boolean pageHeaderBold,
                                            @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            // 소유권·페이지 소속 확인과 길이/글꼴 검증은 서비스가 담당한다.
            diaryPageService.updatePageHeader(diaryId, pageId, userDetails.getId(),
                    pageHeader, pageHeaderFont, pageHeaderBold);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()
                    && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "한 줄 메모를 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * 페이지에 사진(PHOTO)을 한 장 추가한다. 사진 한 장이 요소 한 행이다.
     *
     * <p>사진의 모습(photoStyle)은 어느 자리에서 올렸는지에 따라 정해진다.
     * 값을 보내지 않으면 비운 채로 저장하고 읽을 때 폴라로이드로 본다 —
     * 이 칸이 생기기 전에 붙여 둔 사진과 같은 모습이다.
     * (일반/폴라로이드 두 진입점은 다음 UI 단계에서 붙는다)
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/photo")
    public String createPhotoElement(@PathVariable Long diaryId,
                                     @PathVariable Long pageId,
                                     @RequestParam(value = "image", required = false)
                                     List<MultipartFile> images,
                                     @RequestParam(name = "photoStyle", required = false)
                                     String photoStyle,
                                     @RequestParam(defaultValue = "0") int spread,
                                     @RequestParam(required = false) Integer page,
                                     @AuthenticationPrincipal CustomUserDetails userDetails,
                                     RedirectAttributes redirectAttributes) {
        var result = diaryWriteService.addPhotos(diaryId, pageId, userDetails.getId(), images, photoStyle);
        if (result.error() != null) {
            return redirectWithElementError(result.error(), diaryId, spread, page, redirectAttributes);
        }
        return redirectToEditPage(diaryId, spread, page);
    }

    /**
     * 사진 요소 삭제. DB 행을 먼저 지우고 실제 업로드 파일을 정리한다.
     * 꾸미던 자리를 잃지 않도록 화면 이동 없이 값만 돌려준다. (지운 요소는 화면에서 JS 가 뺀다)
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/photo/delete")
    @ResponseBody
    public ResponseEntity<?> deletePhotoElement(@PathVariable Long diaryId,
                                                @PathVariable Long pageId,
                                                @PathVariable Long elementId,
                                                @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long userId = userDetails.getId();
        String imageUrl;
        try {
            // 소유권·페이지·요소 소속은 서비스가 확인한다.
            DiaryElement existing = diaryElementService.getElement(diaryId, pageId, elementId, userId);
            if (!PHOTO_ELEMENT_TYPE.equals(existing.getElementType())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "사진 요소가 아닙니다.");
            }
            imageUrl = existing.getImageUrl();
            diaryElementService.delete(diaryId, pageId, elementId, userId);
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "사진을 삭제하지 못했습니다.");
        }

        // DB 삭제가 끝난 뒤 실제 파일을 정리한다. (정리 실패는 요청을 깨뜨리지 않는다)
        deleteStoredFile(imageUrl);
        return ResponseEntity.noContent().build();
    }

    /**
     * 페이지에 공용 스티커를 한 장 붙인다.
     * 클라이언트는 스티커 id 만 보내고 실제 경로는 서버가 허용 목록(DiaryStickerCatalog)에서 고른다.
     * 소유권 확인은 기존 요소 생성 흐름(diaryElementService)이 그대로 맡는다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/sticker")
    @ResponseBody
    public ResponseEntity<?> createStickerElement(@PathVariable Long diaryId,
                                                  @PathVariable Long pageId,
                                                  @RequestParam("sticker") String stickerId,
                                                  @AuthenticationPrincipal CustomUserDetails userDetails) {
        DiarySticker sticker = diaryStickerCatalog.find(stickerId).orElse(null);
        if (sticker == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "알 수 없는 스티커입니다."));
        }

        Long userId = userDetails.getId();
        DiaryElement created;
        try {
            // 같은 자리에 겹쳐 쌓이지 않게 이미 붙어 있는 요소 수만큼 조금씩 어긋나게 놓는다.
            int placed = diaryElementService.getElements(diaryId, pageId, userId).size();
            BigDecimal offsetX = STICKER_OFFSET_X_STEP
                    .multiply(BigDecimal.valueOf(placed % STICKER_OFFSET_CYCLE));
            BigDecimal offsetY = STICKER_OFFSET_Y_STEP
                    .multiply(BigDecimal.valueOf(placed % STICKER_OFFSET_CYCLE));

            boolean tape = DiaryStickerKind.isMaskingTape(sticker.imageUrl());
            DiaryElement element = new DiaryElement();
            element.setElementType(STICKER_ELEMENT_TYPE);
            element.setImageUrl(sticker.imageUrl());
            element.setPositionX(STICKER_CENTER.add(offsetX));
            element.setPositionY(STICKER_CENTER.add(offsetY));
            element.setWidth(tape ? TAPE_WIDTH : STICKER_SIZE);
            element.setHeight(tape ? TAPE_HEIGHT : STICKER_HEIGHT);
            // 회전 0 / 겹침 순서는 사진과 같은 기본값을 쓴다.
            created = diaryElementService.create(diaryId, pageId, userId, element);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "스티커를 붙이지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.ok(stickerPayload(diaryId, pageId, created, sticker));
    }

    /**
     * 스티커 요소 삭제.
     * 공용 asset 이므로 DB 행만 지우고 실제 SVG 파일은 건드리지 않는다. (사진 삭제와 다른 점)
     * 사진과 마찬가지로 화면 이동 없이 값만 돌려준다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/sticker/delete")
    @ResponseBody
    public ResponseEntity<?> deleteStickerElement(@PathVariable Long diaryId,
                                                  @PathVariable Long pageId,
                                                  @PathVariable Long elementId,
                                                  @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long userId = userDetails.getId();
        try {
            // 소유권·페이지·요소 소속은 서비스가 확인한다.
            DiaryElement existing = diaryElementService.getElement(diaryId, pageId, elementId, userId);
            if (!STICKER_ELEMENT_TYPE.equals(existing.getElementType())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "스티커 요소가 아닙니다.");
            }
            diaryElementService.delete(diaryId, pageId, elementId, userId);
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "스티커를 떼지 못했습니다.");
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * 페이지에 라벨/떡메모지를 한 장 놓는다.
     *
     * <p>화면은 디자인 code 하나만 보낸다. 유형(NOTE)·자리·크기·겹침 순서는 서버가 정하고,
     * 아는 디자인인지도 서버가 목록(DiaryNoteCatalog)에서 다시 본다.
     * 소유권 확인은 기존 요소 생성 흐름(diaryElementService)이 그대로 맡는다.
     *
     * <p>글은 빈 채로 만든다. 붙이기 전에 무슨 말을 쓸지 정하게 하지 않는다.
     * (글을 채우는 길은 다음 단계에서 붙인다)
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/note")
    @ResponseBody
    public ResponseEntity<?> createNoteElement(@PathVariable Long diaryId,
                                               @PathVariable Long pageId,
                                               @RequestParam("style") String styleType,
                                               @RequestParam(name = "color", required = false)
                                               String colorType,
                                               @AuthenticationPrincipal CustomUserDetails userDetails) {
        DiaryNoteStyle style = diaryNoteCatalog.find(styleType).orElse(null);
        if (style == null) {
            return ResponseEntity.badRequest().body(Map.of("message", "알 수 없는 디자인입니다."));
        }

        Long userId = userDetails.getId();
        DiaryElement created;
        try {
            // 스티커와 같은 규칙으로 조금씩 어긋나게 놓는다. (새 좌표 계산을 만들지 않는다)
            int placed = diaryElementService.getElements(diaryId, pageId, userId).size();
            BigDecimal offsetX = STICKER_OFFSET_X_STEP
                    .multiply(BigDecimal.valueOf(placed % STICKER_OFFSET_CYCLE));
            BigDecimal offsetY = STICKER_OFFSET_Y_STEP
                    .multiply(BigDecimal.valueOf(placed % STICKER_OFFSET_CYCLE));

            boolean label = DiaryNoteStyle.CATEGORY_LABEL.equals(style.category());
            DiaryElement element = new DiaryElement();
            element.setElementType(NOTE_ELEMENT_TYPE);
            element.setStyleType(style.code());
            // 색을 고르지 않았으면 그 모양의 기본색을 쓴다. (판단은 Service 한 곳에서)
            element.setColorType(colorType);
            // 붙인 직후에는 아직 적은 글이 없다. NULL 만 막히므로 빈 글로 둔다.
            element.setTextContent("");
            element.setPositionX(STICKER_CENTER.add(offsetX));
            element.setPositionY(STICKER_CENTER.add(offsetY));
            element.setWidth(label ? LABEL_WIDTH : MEMO_WIDTH);
            element.setHeight(label ? LABEL_HEIGHT : MEMO_HEIGHT);
            // 회전 0 / 겹침 순서는 사진·스티커와 같은 기본값을 쓴다.
            created = diaryElementService.create(diaryId, pageId, userId, element);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "라벨을 붙이지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.ok(notePayload(diaryId, pageId, created, style));
    }

    /**
     * 라벨기로 페이지에 글씨를 붙인다.
     *
     * <p>종이 배경 없이 글자만 놓이는 요소라 그림 파일을 만들지 않는다.
     * 문구 다듬기·길이 제한·글꼴 허용 검사와 자리/크기는 모두 서비스가 정한다.
     * (화면은 무엇을 적을지와 어떤 글꼴로 쓸지만 보낸다)
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/label")
    @ResponseBody
    public ResponseEntity<?> createLabelElement(@PathVariable Long diaryId,
                                                @PathVariable Long pageId,
                                                @RequestParam("text") String text,
                                                @RequestParam(name = "textFont", required = false)
                                                String textFont,
                                                @RequestParam(name = "textColor", required = false)
                                                String textColor,
                                                @AuthenticationPrincipal CustomUserDetails userDetails) {
        DiaryElement created;
        try {
            created = diaryElementService.createLabel(
                    diaryId, pageId, userDetails.getId(), text, textFont, textColor);
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "글씨를 붙이지 못했습니다.");
        }
        return ResponseEntity.ok(labelPayload(diaryId, pageId, created));
    }

    /**
     * 라벨기로 붙인 글씨 떼기.
     * 스티커와 마찬가지로 파일을 갖지 않으므로 DB 행만 지운다.
     * 다른 유형의 요소 번호를 보내도 서비스에서 걸린다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/label/delete")
    @ResponseBody
    public ResponseEntity<?> deleteLabelElement(@PathVariable Long diaryId,
                                                @PathVariable Long pageId,
                                                @PathVariable Long elementId,
                                                @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            diaryElementService.deleteLabel(diaryId, pageId, elementId, userDetails.getId());
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "글씨를 떼지 못했습니다.");
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * 방금 붙인 글씨를 화면이 바로 그릴 수 있도록 값과 저장 주소를 함께 돌려준다.
     * 글꼴 class 도 함께 준다 — 화면이 code 를 다시 class 로 바꾸는 규칙을 갖지 않게 한다.
     */
    private Map<String, Object> labelPayload(Long diaryId, Long pageId, DiaryElement element) {
        String base = "/diaries/" + diaryId + "/pages/" + pageId + "/elements/" + element.getId();
        return Map.ofEntries(
                Map.entry("id", element.getId()),
                Map.entry("elementType", element.getElementType()),
                Map.entry("textContent", element.getTextContent()),
                // 글꼴을 고르지 않은 글씨도 있어 빈 문자열로 내려 준다. (화면은 그대로 붙이기만 한다)
                Map.entry("textFont", element.getTextFont() == null
                        ? "" : element.getTextFont()),
                Map.entry("fontClass", element.getTextFontClass() == null
                        ? "" : element.getTextFontClass()),
                // 글자색도 고르지 않은 글씨가 있어 빈 문자열로 내려 준다.
                // (그때는 화면이 색을 따로 입히지 않고 기본 먹색으로 그린다)
                Map.entry("textColor", element.getTextColor() == null
                        ? "" : element.getTextColor()),
                Map.entry("positionX", element.getPositionX()),
                Map.entry("positionY", element.getPositionY()),
                Map.entry("width", element.getWidth()),
                Map.entry("height", element.getHeight()),
                Map.entry("rotation", element.getRotation()),
                Map.entry("zIndex", element.getZIndex()),
                Map.entry("urls", Map.of(
                        "position", base + "/position",
                        "size", base + "/size",
                        "rotation", base + "/rotation",
                        "layer", base + "/layer",
                        "delete", base + "/label/delete")));
    }

    /**
     * 라벨/떡메모지에 적은 글 저장.
     *
     * <p>바뀌는 것은 글 하나뿐이다. 디자인·자리·크기·회전·겹침 순서는 저장된 값 그대로다.
     * 빈 글도 저장된다 — 다 지우고 나가는 것도 사용자의 선택이다.
     *
     * <p>돌려주는 것은 서버가 다듬어 저장한 글이다.
     * 화면은 그 값으로 다시 그려, 길이를 넘겨 잘렸거나 줄이 합쳐진 경우에도
     * 새로고침 전후가 같아진다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/text")
    @ResponseBody
    public ResponseEntity<?> updateNoteText(@PathVariable Long diaryId,
                                            @PathVariable Long pageId,
                                            @PathVariable Long elementId,
                                            @RequestParam(name = "text", required = false)
                                            String text,
                                            @AuthenticationPrincipal CustomUserDetails userDetails) {
        DiaryElement saved;
        try {
            saved = diaryElementService.updateNoteText(
                    diaryId, pageId, elementId, userDetails.getId(), text);
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "글을 저장하지 못했습니다.");
        }
        return ResponseEntity.ok(Map.of("textContent", saved.getTextContent()));
    }

    /**
     * 라벨/떡메모지 삭제.
     * 스티커와 마찬가지로 파일을 갖지 않으므로 DB 행만 지운다. (사진 삭제와 다른 점)
     * 다른 유형의 요소 번호를 보내도 여기서 걸린다.
     */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/note/delete")
    @ResponseBody
    public ResponseEntity<?> deleteNoteElement(@PathVariable Long diaryId,
                                               @PathVariable Long pageId,
                                               @PathVariable Long elementId,
                                               @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long userId = userDetails.getId();
        try {
            // 소유권·페이지·요소 소속은 서비스가 확인한다.
            DiaryElement existing = diaryElementService.getElement(diaryId, pageId, elementId, userId);
            if (!NOTE_ELEMENT_TYPE.equals(existing.getElementType())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "라벨/메모지 요소가 아닙니다.");
            }
            diaryElementService.delete(diaryId, pageId, elementId, userId);
        } catch (ResponseStatusException exception) {
            return elementErrorResponse(exception, "라벨을 떼지 못했습니다.");
        }
        return ResponseEntity.noContent().build();
    }

    /**
     * 방금 놓은 라벨/떡메모지를 화면이 바로 그릴 수 있도록 좌표/크기와 저장 주소를 함께 돌려준다.
     * 모양 class 도 함께 준다 — 화면이 code 를 다시 class 로 바꾸는 규칙을 갖지 않게 한다.
     */
    private Map<String, Object> notePayload(Long diaryId, Long pageId,
                                            DiaryElement element, DiaryNoteStyle style) {
        String base = "/diaries/" + diaryId + "/pages/" + pageId + "/elements/" + element.getId();
        return Map.ofEntries(
                Map.entry("id", element.getId()),
                Map.entry("elementType", element.getElementType()),
                Map.entry("styleType", element.getStyleType()),
                Map.entry("styleClass", element.getNoteStyleClass()),
                // 색을 쓰지 않는 요소도 있어 빈 문자열로 내려 준다. (화면은 그대로 붙이기만 한다)
                Map.entry("colorType", element.getColorType() == null
                        ? "" : element.getColorType()),
                Map.entry("colorClass", element.getNoteColorClass() == null
                        ? "" : element.getNoteColorClass()),
                Map.entry("label", style.label()),
                Map.entry("textContent", element.getTextContent()),
                Map.entry("positionX", element.getPositionX()),
                Map.entry("positionY", element.getPositionY()),
                Map.entry("width", element.getWidth()),
                Map.entry("height", element.getHeight()),
                Map.entry("rotation", element.getRotation()),
                Map.entry("zIndex", element.getZIndex()),
                Map.entry("urls", Map.of(
                        "position", base + "/position",
                        "size", base + "/size",
                        "rotation", base + "/rotation",
                        "layer", base + "/layer",
                        "text", base + "/text",
                        "delete", base + "/note/delete")));
    }

    /**
     * 요소 조작 요청의 오류 응답.
     * 없는 요소/남의 요소는 그대로 다시 던져 기존 404 정책(정보를 드러내지 않음)을 지킨다.
     */
    private ResponseEntity<?> elementErrorResponse(ResponseStatusException exception,
                                                   String defaultMessage) {
        if (exception.getStatusCode().is4xxClientError()
                && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
            return ResponseEntity.status(exception.getStatusCode())
                    .body(Map.of("message", exception.getReason() == null
                            ? defaultMessage : exception.getReason()));
        }
        throw exception;
    }

    /**
     * 새로 붙인 스티커를 화면이 바로 그릴 수 있도록 좌표/크기와 저장 주소를 함께 돌려준다.
     * 되풀이해서 그리는 스티커면 조각 경로도 같이 준다. (새로고침 전후 모습이 같아진다)
     */
    private Map<String, Object> stickerPayload(Long diaryId, Long pageId,
                                               DiaryElement element, DiarySticker sticker) {
        String base = "/diaries/" + diaryId + "/pages/" + pageId + "/elements/" + element.getId();
        Map<String, String> repeat = sticker.isRepeating()
                ? Map.of("left", sticker.repeat().leftUrl(),
                         "center", sticker.repeat().centerUrl(),
                         "right", sticker.repeat().rightUrl())
                : Map.of();
        return Map.ofEntries(
                Map.entry("id", element.getId()),
                Map.entry("imageUrl", element.getImageUrl()),
                Map.entry("label", sticker.name()),
                Map.entry("repeat", repeat),
                // 방금 붙인 스티커도 화면에서 곧바로 마스킹테이프로 다뤄지게 함께 알려 준다.
                Map.entry("maskingTape", DiaryStickerKind.isMaskingTape(element.getImageUrl())),
                Map.entry("positionX", element.getPositionX()),
                Map.entry("positionY", element.getPositionY()),
                Map.entry("width", element.getWidth()),
                Map.entry("height", element.getHeight()),
                Map.entry("rotation", element.getRotation()),
                Map.entry("zIndex", element.getZIndex()),
                Map.entry("urls", Map.of(
                        "position", base + "/position",
                        "size", base + "/size",
                        "rotation", base + "/rotation",
                        "layer", base + "/layer",
                        "delete", base + "/sticker/delete")));
    }

    /** 드래그로 옮긴 위치 저장. 화면 갱신 없이 좌표만 반영한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/position")
    @ResponseBody
    public ResponseEntity<?> moveElement(@PathVariable Long diaryId,
                                         @PathVariable Long pageId,
                                         @PathVariable Long elementId,
                                         @RequestParam BigDecimal positionX,
                                         @RequestParam BigDecimal positionY,
                                         @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            diaryElementService.move(diaryId, pageId, elementId, userDetails.getId(),
                    positionX, positionY);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "위치를 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.noContent().build();
    }

    /** 조절한 크기 저장. 화면 갱신 없이 크기만 반영한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/size")
    @ResponseBody
    public ResponseEntity<?> resizeElement(@PathVariable Long diaryId,
                                           @PathVariable Long pageId,
                                           @PathVariable Long elementId,
                                           @RequestParam BigDecimal width,
                                           @RequestParam BigDecimal height,
                                           @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            diaryElementService.resize(diaryId, pageId, elementId, userDetails.getId(),
                    width, height);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "크기를 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.noContent().build();
    }

    /** 회전한 각도 저장. 화면 갱신 없이 회전값만 반영한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/rotation")
    @ResponseBody
    public ResponseEntity<?> rotateElement(@PathVariable Long diaryId,
                                           @PathVariable Long pageId,
                                           @PathVariable Long elementId,
                                           @RequestParam BigDecimal rotation,
                                           @AuthenticationPrincipal CustomUserDetails userDetails) {
        try {
            diaryElementService.rotate(diaryId, pageId, elementId, userDetails.getId(), rotation);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "회전 각도를 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }
        return ResponseEntity.noContent().build();
    }

    /** 겹침 순서를 한 단계 앞/뒤로 옮긴다. 새 순서는 서버가 계산한다. */
    @PostMapping("/{diaryId:\\d+}/pages/{pageId:\\d+}/elements/{elementId:\\d+}/layer")
    @ResponseBody
    public ResponseEntity<?> changeElementLayer(@PathVariable Long diaryId,
                                                @PathVariable Long pageId,
                                                @PathVariable Long elementId,
                                                @RequestParam String direction,
                                                @AuthenticationPrincipal CustomUserDetails userDetails) {
        boolean forward = "FORWARD".equalsIgnoreCase(direction);
        if (!forward && !"BACKWARD".equalsIgnoreCase(direction)) {
            return ResponseEntity.badRequest().body(Map.of("message", "잘못된 요청입니다."));
        }

        List<DiaryElement> ordered;
        try {
            ordered = diaryElementService.changeLayer(
                    diaryId, pageId, elementId, userDetails.getId(), forward);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return ResponseEntity.status(exception.getStatusCode())
                        .body(Map.of("message", exception.getReason() == null
                                ? "겹침 순서를 저장하지 못했습니다." : exception.getReason()));
            }
            throw exception;
        }

        // 화면이 바로 갱신할 수 있도록 정리된 순서를 돌려준다.
        List<Map<String, Object>> layers = ordered.stream()
                .map(element -> Map.<String, Object>of(
                        "id", element.getId(), "zIndex", element.getZIndex()))
                .toList();
        return ResponseEntity.ok(Map.of("elements", layers));
    }

    /** 펼친 장의 요소를 읽는다. 페이지가 없으면 조회하지 않는다. */
    private List<DiaryElement> pageElements(Long diaryId, DiaryPage page, Long userId) {
        if (page == null) {
            return List.of();
        }
        return diaryElementService.getElements(diaryId, page.getId(), userId);
    }

    /** 작업 후에는 보고 있던 펼침 위치로, 편집 화면 그대로 돌아온다. */
    private String redirectToSpread(Long diaryId, int spread) {
        return redirectToEditPage(diaryId, spread, null);
    }

    /** 편집 모드는 한 장만 보여주므로 편집 중이던 페이지(pageOrder)까지 유지한다. */
    private String redirectToEditPage(Long diaryId, int spread, Integer pageOrder) {
        return "redirect:/diaries/" + diaryId + "?spread=" + Math.max(spread, 0) + "&edit=true"
                + (pageOrder == null ? "" : "&page=" + pageOrder);
    }

    private String redirectWithElementError(ResponseStatusException exception,
                                            Long diaryId,
                                            int spread,
                                            RedirectAttributes redirectAttributes) {
        return redirectWithElementError(exception, diaryId, spread, null, redirectAttributes);
    }

    private String redirectWithElementError(ResponseStatusException exception,
                                            Long diaryId,
                                            int spread,
                                            Integer pageOrder,
                                            RedirectAttributes redirectAttributes) {
        if (exception.getStatusCode().is4xxClientError()
                && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
            redirectAttributes.addFlashAttribute("diaryPageError", exception.getReason());
            return redirectToEditPage(diaryId, spread, pageOrder);
        }
        throw exception;
    }

    /** 다이어리 마지막 장 뒤에 새 페이지를 추가한다. (순서는 서비스가 정한다) */
    @PostMapping("/{diaryId:\\d+}/pages")
    public String createPage(@PathVariable Long diaryId,
                             @ModelAttribute DiaryPage pageForm,
                             BindingResult bindingResult,
                             @AuthenticationPrincipal CustomUserDetails userDetails,
                             RedirectAttributes redirectAttributes) {
        // 페이지 추가 폼은 읽기 화면 상단에 있으므로 실패하면 읽기 화면으로 되돌아온다.
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute("diaryPageError", "페이지 날짜를 올바르게 선택해 주세요.");
            return "redirect:/diaries/" + diaryId;
        }

        DiaryPage added;
        try {
            DiaryPage page = new DiaryPage();
            page.setPageDate(pageForm.getPageDate());
            page.setBackgroundType(pageForm.getBackgroundType());
            added = diaryPageService.append(diaryId, userDetails.getId(), page);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()
                    && !HttpStatus.NOT_FOUND.equals(exception.getStatusCode())) {
                redirectAttributes.addFlashAttribute("diaryPageError", exception.getReason());
                return "redirect:/diaries/" + diaryId;
            }
            throw exception;
        }

        redirectAttributes.addFlashAttribute("diaryMessage", "새 페이지가 추가되었습니다.");
        // 편집 모드는 한 장씩 보므로 방금 추가한 장을 바로 열어 준다.
        return "redirect:/diaries/" + diaryId + "?edit=true&page=" + added.getPageOrder();
    }

    /** 새 여행일기 작성 화면 */
    @GetMapping("/new")
    public String newDiaryForm(@AuthenticationPrincipal CustomUserDetails userDetails,
                               Model model) {
        model.addAttribute("diaryForm", new Diary());
        addNewFormAttributes(model, userDetails.getId());
        model.addAttribute("pageTitle", "새 여행일기");
        return "diary/new";
    }

    /** 새 여행일기 저장. 소유자는 요청 값이 아니라 현재 사용자로 설정한다. */
    @PostMapping
    public String createDiary(@ModelAttribute("diaryForm") Diary diaryForm,
                              BindingResult bindingResult,
                              @RequestParam(value = "coverImage", required = false)
                              MultipartFile coverImage,
                              @RequestParam(required = false) String coverSelectionType,
                              @RequestParam(required = false) Long customCoverDesignId,
                              @AuthenticationPrincipal CustomUserDetails userDetails,
                              Model model,
                              RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return renderNewForm(model, "여행 기간을 올바르게 입력해 주세요.");
        }

        try {
            diaryWriteService.create(userDetails.getId(), diaryForm, coverImage,
                    coverSelectionType, customCoverDesignId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                return renderNewForm(model, exception.getReason());
            }
            throw exception;
        } catch (UnsupportedImageFormatException exception) {
            return renderNewForm(model, exception.getMessage());
        }

        redirectAttributes.addFlashAttribute("diaryMessage", "여행일기가 만들어졌습니다.");
        return "redirect:/diaries";
    }

    /** 입력값을 그대로 둔 채 오류 메시지와 함께 작성 화면을 다시 보여준다. */
    private String renderNewForm(Model model, String errorMessage) {
        model.addAttribute("diaryError", errorMessage);
        addNewFormAttributes(model, currentUserId());
        model.addAttribute("pageTitle", "새 여행일기");
        return "diary/new";
    }

    /**
     * 작성 화면이 표지를 고르는 데 필요한 것들.
     * 기본 표지 8종과 함께, 내가 저장해 둔 표지 디자인을 완성된 모습으로 보여 준다.
     * 요소는 디자인마다 따로 묻지 않고 한 번에 읽는다. (보관함 목록과 같은 길)
     */
    private void addNewFormAttributes(Model model, Long userId) {
        model.addAttribute("coverStyles", DiaryCoverStyle.values());
        model.addAttribute("notebookTypes", DiaryNotebookType.values());

        List<DiaryCoverDesign> designs = diaryCoverDesignService.getMyDesigns(userId);
        model.addAttribute("coverDesigns", designs);
        model.addAttribute("coverElementsByDesign", diaryCoverDesignElementService
                .getElementsByDesign(designs.stream().map(DiaryCoverDesign::getId).toList(), userId));
        model.addAttribute("stickerRepeats", diaryStickerCatalog.getRepeatsByImageUrl());
    }

    /** 오류로 화면을 다시 그릴 때 쓰는 현재 사용자. (요청 값이 아니라 인증 정보에서 읽는다) */
    private Long currentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ((CustomUserDetails) principal).getId();
    }

    /**
     * 이 화면에서 다룬 개인 사진 파일 하나를 정리한다.
     *
     * <p>지우는 자리는 private 저장소 한 곳이다. 아직 옮기지 않은 예전 파일도 그쪽이 함께
     * 정리한다. 관리 대상이 아닌 경로(공용 스티커 등)는 저장소가 스스로 걸러 낸다.
     */
    private void deleteStoredFile(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) return;
        try {
            diaryPrivatePhotoStorage.delete(imageUrl);
        } catch (RuntimeException ignored) {
            // 파일 정리 실패는 요청을 깨뜨리지 않는다.
        }
    }
}
