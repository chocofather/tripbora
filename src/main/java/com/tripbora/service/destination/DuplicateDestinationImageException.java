package com.tripbora.service.destination;

/**
 * 저장 트랜잭션 안에서 같은 사진이 이미 이 여행지에 있음을 확인했다. 한 장도 저장하지 않는다.
 * 어느 공급자의 사진인지는 메시지에 담는다. 메시지는 관리자 화면에 그대로 보여 준다.
 * 지금은 Commons 저장이 쓰며, Pixabay 저장은 아직 PixabayPhotoException을 던진다.
 *
 * <p>관리자 화면과 API가 입력 오류(400)로 다루도록 {@link IllegalArgumentException}을 잇는다.</p>
 */
public class DuplicateDestinationImageException extends IllegalArgumentException {
    public DuplicateDestinationImageException(String message) {
        super(message);
    }
}
