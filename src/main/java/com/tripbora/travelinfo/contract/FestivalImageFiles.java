package com.tripbora.travelinfo.contract;

/**
 * 축제가 필요로 하는 저장된 사진 파일의 삭제 계약.
 *
 * <p>축제 사진은 관광공사에서 내려받을 때만 생기고 저장 위치와 파일 이름 규칙은 내려받는 쪽이 정한다.
 * 축제가 외부 자료 수집을 거꾸로 참조하지 않게 하려고 인터페이스를 여기에 두고 그쪽이 구현한다.
 */
public interface FestivalImageFiles {

    /**
     * 되돌릴 수 없으므로 축제 삭제가 커밋된 뒤에만 호출한다.
     *
     * @return 파일을 지웠으면 {@code true}. 관리하는 경로가 아니거나 파일이 없으면 {@code false}
     */
    boolean deleteDownloadedFestivalImage(String localImageUrl);
}
