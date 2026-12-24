package com.tripbora.diary.contract;

import com.tripbora.repository.diary.DiaryCoverDesignMapper;
import com.tripbora.repository.diary.DiaryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 최종 탈퇴 파기에서 회원의 일기와 표지 디자인을 정리하는 계약.
 *
 * <p>회원 행을 잠근 파기 트랜잭션에만 참여한다. 행을 지우면 경로를 다시 알 수 없으므로
 * 호출자는 {@link #findUploadedImageUrls}로 받은 경로를 기록한 뒤에 {@link #deleteAll}을 부른다.
 * 공유 표지와 공유 사진은 회원 파일이 아니라 공유 자산이므로 다루지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MemberDiaryCleanup {
    private final DiaryMapper diaryMapper;
    private final DiaryCoverDesignMapper diaryCoverDesignMapper;

    /** 일기와 적용된 표지, 보관함 표지 디자인이 쓰는 업로드 파일 경로를 이 순서로 돌려준다. */
    public List<String> findUploadedImageUrls(Long userId) {
        List<String> imageUrls = new ArrayList<>(diaryMapper.findDiaryImageUrlsByUserId(userId));
        imageUrls.addAll(diaryCoverDesignMapper.findCoverDesignImageUrlsByUserId(userId));
        return imageUrls;
    }

    /** 페이지와 요소는 FK CASCADE로 함께 지워진다. */
    public void deleteAll(Long userId) {
        diaryMapper.deleteAllByUserId(userId);
        diaryCoverDesignMapper.deleteAllByUserId(userId);
    }
}
