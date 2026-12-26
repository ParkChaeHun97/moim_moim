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

import static org.assertj.core.api.AssertionsForInterfaceTypes.assertThat;

@SpringBootTest
class AuthConcurrencyTest {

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
        memberRepository.deleteAll();   // H2라 안전, member를 먼저 지웁니다
        regionRepository.deleteAll();
    }

    @Test
    @DisplayName("같은 닉네임으로 동시에 가입하면 한 명만 성공하고 나머지는 DUPLICATE_NICKNAME이다")
    void register_concurrent_sameNickname() throws Exception {
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        AtomicInteger success = new AtomicInteger();
        List<ErrorCode> businessErrors = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> unexpected = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            int n = i;
            pool.submit(() -> {

                RegisterRequest request = RegisterRequest.builder()
                        .email("user" + n + "@test.com")   // 이메일은 모두 다르게
                        .password("password123")
                        .nickname("동시닉네임")             // 닉네임은 모두 같게
                        .regionId(regionId)
                        .build();
                try {
                    ready.countDown();
                    start.await();                          // 동시에 출발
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

        System.out.println("success=" + success.get()
                + ", errors=" + businessErrors
                + ", unexpected=" + unexpected);

        assertThat(unexpected).isEmpty();
        assertThat(success.get()).isEqualTo(1);
        assertThat(businessErrors).hasSize(9).containsOnly(ErrorCode.DUPLICATE_NICKNAME);
        assertThat(memberRepository.count()).isEqualTo(1);
    }
}
