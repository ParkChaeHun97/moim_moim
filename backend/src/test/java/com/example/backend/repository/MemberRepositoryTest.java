package com.example.backend.repository;

import com.example.backend.dto.RegisterRequest;
import com.example.backend.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;

@DataJpaTest
class MemberRepositoryTest {

    @Autowired
    private MemberRepository memberRepository;

    @Test
    @DisplayName("닉네임 존재 여부는 대소문자를 구분하지 않고 확인한다")
    void existsByNicknameIgnoreCase_ignoresCase() {
        // given: nickname "Tester"인 회원 저장
        RegisterRequest request = RegisterRequest.builder()
                .email("test@test.com")
                .password("password123")
                .nickname("Tester")
                .build();

        Member member = Member.createNewMember(request, "encode-password", null);
        memberRepository.saveAndFlush(member);

        // when & then: "tester", "TESTER", "Tester" 모두 true, "Tester2"는 false
        assertThat(memberRepository.existsByNicknameIgnoreCase("Tester")).isTrue();
        assertThat(memberRepository.existsByNicknameIgnoreCase("tester")).isTrue();
        assertThat(memberRepository.existsByNicknameIgnoreCase("TESTER")).isTrue();
        assertThat(memberRepository.existsByNicknameIgnoreCase("Tester2")).isFalse();
    }
}
