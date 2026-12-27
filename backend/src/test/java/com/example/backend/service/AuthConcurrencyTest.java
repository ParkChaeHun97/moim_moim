package com.example.backend.service;

import com.example.backend.common.exception.CustomException;
import com.example.backend.common.exception.ErrorCode;
import com.example.backend.dto.RegisterRequest;
import com.example.backend.entity.Region;
import com.example.backend.repository.MemberRepository;
import com.example.backend.repository.RegionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AuthConcurrencyTest {

    private static final int THREADS = 10;

    @Autowired
    AuthService authService;
    @Autowired
    MemberRepository memberRepository;
    @Autowired
    RegionRepository regionRepository;

    private Long regionId;

    @BeforeEach
    void setUp() {
        Region region = regionRepository.save(Region.builder()
                .name("지역1")
                .depth(null)
                .parentId(null)
                .build());
        regionId = region.getId();
    }

    @AfterEach
    void tearDown() {
        memberRepository.deleteAll();   // H2라 안전, member를 먼저 지운다
        regionRepository.deleteAll();
    }

    private record Result(int success, List<ErrorCode> businessErrors, List<Throwable> unexpected) {
    }

    /** n번째 스레드가 보낼 요청을 만들어 THREADS개 스레드가 동시에 가입을 시도한다. */
    private Result registerConcurrently(IntFunction<RegisterRequest> requestFactory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);

        AtomicInteger success = new AtomicInteger();
        List<ErrorCode> businessErrors = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> unexpected = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < THREADS; i++) {
            int n = i;
            pool.submit(() -> {
                RegisterRequest request = requestFactory.apply(n);
                try {
                    ready.countDown();
                    start.await();                  // 동시에 출발
                    authService.register(request);
                    success.incrementAndGet();
                } catch (CustomException e) {
                    businessErrors.add(e.getErrorCode());
                } catch (Throwable t) {
                    unexpected.add(t);
                }
            });
        }

        ready.await();
        start.countDown();
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        return new Result(success.get(), businessErrors, unexpected);
    }

    private RegisterRequest request(String email, String nickname) {
        return RegisterRequest.builder()
                .email(email)
                .password("password123")
                .nickname(nickname)
                .regionId(regionId)
                .build();
    }

    @Test
    @DisplayName("같은 닉네임으로 동시에 가입하면 한 명만 성공하고 나머지는 DUPLICATE_NICKNAME이다")
    void register_concurrent_sameNickname() throws Exception {
        Result result = registerConcurrently(n -> request("user" + n + "@test.com", "동시닉네임"));

        assertThat(result.unexpected()).isEmpty();
        assertThat(result.success()).isEqualTo(1);
        assertThat(result.businessErrors()).hasSize(THREADS - 1).containsOnly(ErrorCode.DUPLICATE_NICKNAME);
        assertThat(memberRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 이메일로 동시에 가입하면 한 명만 성공하고 나머지는 DUPLICATE_EMAIL이다")
    void register_concurrent_sameEmail() throws Exception {
        Result result = registerConcurrently(n -> request("same@test.com", "동시닉" + n));

        assertThat(result.unexpected()).isEmpty();
        assertThat(result.success()).isEqualTo(1);
        assertThat(result.businessErrors()).hasSize(THREADS - 1).containsOnly(ErrorCode.DUPLICATE_EMAIL);
        assertThat(memberRepository.count()).isEqualTo(1);
    }
}