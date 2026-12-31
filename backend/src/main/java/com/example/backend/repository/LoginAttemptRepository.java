package com.example.backend.repository;

import java.time.Duration;

public interface LoginAttemptRepository {
    int getFailCount(String key);
    int increaseFailCount(String key, Duration lockDuration);
    void reset(String key);
}
