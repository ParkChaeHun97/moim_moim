package com.example.backend.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;

@Repository
@RequiredArgsConstructor
public class RedisLoginAttemptRepository implements LoginAttemptRepository {

    private static final String LOGIN_PREFIX = "RL:login:";

    private final StringRedisTemplate redisTemplate;

    @Override
    public int getFailCount(String key) {
        String value = redisTemplate.opsForValue().get(LOGIN_PREFIX + key);
        return value == null ? 0 : Integer.parseInt(value);
    }

    @Override
    public int increaseFailCount(String key, Duration lockDuration) {
        String redisKey = LOGIN_PREFIX + key;
        Long count = redisTemplate.opsForValue().increment(redisKey);   // 원자적 증가
        redisTemplate.expire(redisKey, lockDuration);                   // 마지막 실패 기준 15분
        return count == null ? 0 : count.intValue();
    }

    @Override
    public void reset(String key) {
        redisTemplate.delete(LOGIN_PREFIX + key);
    }
}