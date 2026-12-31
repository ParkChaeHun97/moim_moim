package com.example.backend.service;

import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.repository.LoginAttemptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    static final int MAX_FAILS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private final LoginAttemptRepository loginAttemptRepository;

    public void checkNotBlocked(String email, String ip) {
        if (loginAttemptRepository.getFailCount(key(email, ip)) >= MAX_FAILS) { // 5번 이상 시도된 경우
            throw new CustomException(ErrorCode.TOO_MANY_LOGIN_ATTEMPTS);
        }
    }

    public void recordFailure(String email, String ip) {
        loginAttemptRepository.increaseFailCount(key(email, ip), LOCK_DURATION);
    }

    public void reset(String email, String ip) {
        loginAttemptRepository.reset(key(email, ip));
    }

    // MySQL 이메일 비교가 대소문자를 구분하지 않아서 정규화해야한다.
    private String key(String email, String ip) {
        return email.trim().toLowerCase() + ":" + ip;
    }
}
