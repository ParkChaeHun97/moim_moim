package com.example.backend.service;


import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.repository.LoginAttemptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginAttemptServiceTest {

    private FakeLoginAttemptRepository repository;
    private LoginAttemptService service;

    @BeforeEach
    void setUp() {
        repository = new FakeLoginAttemptRepository();
        service = new LoginAttemptService(repository);
    }

    private void fail(String email, String ip, int times) {
        for (int i = 0; i < times; i++) {
            service.recordFailure(email, ip);
        }
    }

    @Test
    @DisplayName("실패가 4번이면 아직 차단되지 않는다")
    void checkNotBlocked_4fails_notBlocked() {
        fail("a@test.com", "1.1.1.1", 4);

        assertThatCode(() -> service.checkNotBlocked("a@test.com", "1.1.1.1"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("실패가 5번이면 TOO_MANY_LOGIN_ATTEMPTS로 차단된다")
    void checkNotBlocked_5fails_blocked() {
        fail("a@test.com", "1.1.1.1", 5);

        assertThatThrownBy(() -> service.checkNotBlocked("a@test.com", "1.1.1.1"))
                .isInstanceOfSatisfying(CustomException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_LOGIN_ATTEMPTS));
    }

    @Test
    @DisplayName("성공 후 초기화하면 실패 횟수가 0부터 다시 센다")
    void reset_clearsCounter() {
        fail("a@test.com", "1.1.1.1", 4);
        service.reset("a@test.com", "1.1.1.1");
        fail("a@test.com", "1.1.1.1", 4);

        assertThatCode(() -> service.checkNotBlocked("a@test.com", "1.1.1.1"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("IP가 다르면 카운터가 분리된다")
    void counter_isSeparatedByIp() {
        fail("a@test.com", "1.1.1.1", 5);

        assertThatCode(() -> service.checkNotBlocked("a@test.com", "2.2.2.2"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("이메일의 대소문자와 앞뒤 공백이 달라도 같은 카운터를 쓴다")
    void counter_normalizesEmail() {
        fail("A@Test.com ", "1.1.1.1", 5);

        assertThatThrownBy(() -> service.checkNotBlocked("a@test.com", "1.1.1.1"))
                .isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("잠금 시간(15분)을 저장소에 전달한다")
    void recordFailure_passesLockDuration() {
        service.recordFailure("a@test.com", "1.1.1.1");

        assertThat(repository.lastLockDuration).isEqualTo(Duration.ofMinutes(15));
    }

    static class FakeLoginAttemptRepository implements LoginAttemptRepository {
        private final Map<String, Integer> counts = new HashMap<>();
        Duration lastLockDuration;

        @Override
        public int getFailCount(String key) {
            return counts.getOrDefault(key, 0);
        }

        @Override
        public int increaseFailCount(String key, Duration lockDuration) {
            lastLockDuration = lockDuration;
            return counts.merge(key, 1, Integer::sum);
        }

        @Override
        public void reset(String key) {
            counts.remove(key);
        }
    }
}
