package com.tripbora;

import com.tripbora.community.application.TravelInfoBookmarkService;
import com.tripbora.identity.contract.AccountPurger;
import com.tripbora.identity.contract.MemberAccountPurge;
import com.tripbora.operations.application.AccountPurgeTransactionService;
import com.tripbora.service.category.CountryCategorySeedTransactionService;
import com.tripbora.service.comment.DestinationCommentTranslationSourceReader;
import com.tripbora.service.course.CourseCommentTranslationSourceReader;
import com.tripbora.service.course.CourseTranslationSourceReader;
import com.tripbora.service.email.EmailService;
import com.tripbora.service.post.PostCommentTranslationSourceReader;
import com.tripbora.service.post.UserPostTranslationSourceReader;
import com.tripbora.service.translation.TranslatableContentType;
import com.tripbora.service.translation.TranslationSourceRegistry;
import com.tripbora.travelinfo.contract.TravelInfoBookmarks;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        // Flyway 는 기동 중에 DB 에 바로 붙는다. 이 테스트는 실제 DB 없이 컨텍스트만 본다.
        "spring.flyway.enabled=false",
        "spring.mail.username=",
        "spring.mail.password=",
        "spring.security.oauth2.client.registration.google.client-id=test-google-client",
        "spring.security.oauth2.client.registration.google.client-secret=test-google-secret",
        "spring.security.oauth2.client.registration.kakao.client-id=test-kakao-client",
        "spring.security.oauth2.client.registration.kakao.client-secret=test-kakao-secret",
        "spring.security.oauth2.client.registration.naver.client-id=test-naver-client",
        "spring.security.oauth2.client.registration.naver.client-secret=test-naver-secret"
})
class TripBoraApplicationTests {

    @Autowired private EmailService emailService;
    @Autowired private TranslationSourceRegistry sources;
    @Autowired private AccountPurger accountPurger;
    @Autowired private MemberAccountPurge memberAccountPurge;
    @Autowired private TravelInfoBookmarks travelInfoBookmarks;
    @MockitoBean private ClientRegistrationRepository clientRegistrationRepository;
    /*
      기준 데이터 적재는 실제 DB 를 요구한다. 이 테스트가 보는 것은 "메일 자격증명 없이도
      컨텍스트가 뜨는가" 이므로 저장 경계만 가짜로 바꾼다.
      적재 자체의 동작은 CountryCategoryLoaderTest 와
      CountryCategorySeedTransactionServiceTest 가 따로 확인한다.
    */
    @MockitoBean private CountryCategorySeedTransactionService countryCategorySeedService;

    @Test
    void contextLoadsWithoutMailCredentials() {
        assertThat(emailService).isNotNull();
    }

    @Test
    void registersEachContentOwnersTranslationReader() {
        assertThat(sources.get(TranslatableContentType.COURSE)).isInstanceOf(CourseTranslationSourceReader.class);
        assertThat(sources.get(TranslatableContentType.COURSE_COMMENT))
                .isInstanceOf(CourseCommentTranslationSourceReader.class);
        assertThat(sources.get(TranslatableContentType.DESTINATION_COMMENT))
                .isInstanceOf(DestinationCommentTranslationSourceReader.class);
        assertThat(sources.get(TranslatableContentType.POST_COMMENT))
                .isInstanceOf(PostCommentTranslationSourceReader.class);
        assertThat(sources.get(TranslatableContentType.USER_POST)).isInstanceOf(UserPostTranslationSourceReader.class);
    }

    /** 배치와 유예 판정이 받는 파기 구현은 하나이고, 트랜잭션 프록시를 거친다. */
    @Test
    void accountPurgeRunsBehindTransactionalProxies() {
        assertThat(AopUtils.getTargetClass(accountPurger)).isEqualTo(AccountPurgeTransactionService.class);
        assertThat(AopUtils.isAopProxy(accountPurger)).isTrue();
        // 위임한 회원 단계는 파기 트랜잭션 없이 시작하지 못한다. DB에 연결하기 전에 거절한다.
        assertThatThrownBy(() -> memberAccountPurge.lockTarget(1L, LocalDateTime.now()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** 여행정보와 축제가 받는 북마크 구현은 하나이고, 글을 지우는 트랜잭션 밖에서는 북마크를 지우지 않는다. */
    @Test
    void travelInfoBookmarksAreProvidedByCommunityBehindATransactionalProxy() {
        assertThat(AopUtils.getTargetClass(travelInfoBookmarks)).isEqualTo(TravelInfoBookmarkService.class);
        assertThat(AopUtils.isAopProxy(travelInfoBookmarks)).isTrue();
        assertThatThrownBy(() -> travelInfoBookmarks.deleteAllForInfo(1L))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

}
