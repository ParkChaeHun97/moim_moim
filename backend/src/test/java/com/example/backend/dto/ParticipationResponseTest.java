package com.example.backend.dto;

import com.example.backend.entity.Member;
import com.example.backend.entity.Participation;
import com.example.backend.enums.ParticipationStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ParticipationResponseTest {

    private final ObjectMapper objectMapper =
            new ObjectMapper().registerModule(new JavaTimeModule());   // appliedAt이 LocalDateTime이라 필요

    @Test
    @DisplayName("참가자 응답에는 신청자의 이메일 값이 포함되지 않는다")
    void from_doesNotExposeEmail() throws Exception {
        // given
        Member applicant = Member.builder()
                .id(1L)
                .nickname("신청자")
                .email("secret-applicant@test.com")
                .build();

        Participation participation = Participation.builder().member(applicant).status(ParticipationStatus.APPLIED).build();

        // when
        ParticipationResponse response = ParticipationResponse.from(participation);
        String json = objectMapper.writeValueAsString(response);

        // then
        assertThat(json).doesNotContain("secret-applicant@test.com");
        assertThat(json).contains("신청자");        // 직렬화가 실제로 됐는지 확인하는 안전장치
    }
}
